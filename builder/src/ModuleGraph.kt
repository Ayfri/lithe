package io.github.ayfri.lithe.builder

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension

/** A project module as the builds see it: its sources and the sibling modules it lists by relative path under `dependencies:`. */
class KotlinModule(val dir: Path, val dependencies: List<KotlinModule>) {
	val name = dir.fileName.toString()
	private val yaml = Files.readString(dir.resolve("module.yaml"))

	/** A `kmp/` product keeps its shared code in `src` and platform code in `src@js` or `src@jvm`, any other product compiles `src` and `src@js` as one. */
	val multiplatform = "kmp/" in yaml
	val compose = COMPOSE.containsMatchIn(yaml)

	/** Listed on every access: files are added and removed while the server runs. */
	fun sources(platform: String) = kotlinFiles(dir.resolve("src")) + kotlinFiles(dir.resolve("src@$platform"))
	val commonSources get() = if (multiplatform) kotlinFiles(dir.resolve("src")) else emptyList()

	/** Changes when a source or the module file changes: the dev build recompiles the module when it differs from the last compiled one. */
	fun stamp() = (sources("js") + listOf(dir.resolve("module.yaml"))).map { "$it ${Files.getLastModifiedTime(it).toMillis()} ${Files.size(it)}" }

	private companion object {
		val COMPOSE = Regex("""(?m)^\s*compose:\s*(enabled|\n\s+enabled:\s*true)\s*$""")
	}
}

private fun kotlinFiles(dir: Path): List<Path> =
	if (Files.isDirectory(dir)) Files.walk(dir).use { files -> files.filter { it.extension == "kt" }.sorted().toList() } else emptyList()

private val DEPENDENCIES_KEY = Regex("""dependencies(@\w+)?:\s*""")
private val RELATIVE_DEPENDENCY = Regex("""^\s+-\s+(\.\.?/[^\s:#]+)""")

/**
 * The module in [moduleDir] and, recursively, the modules it lists by relative path (`- ../../runtime`), dependencies first and [moduleDir] last. It is a
 * line scan of `module.yaml`, not a YAML parser, which is enough for that list.
 */
fun loadModules(moduleDir: Path): List<KotlinModule> = mutableListOf<KotlinModule>().also { load(moduleDir, mutableMapOf(), it) }

/** [seen] maps a directory to its module, or to null while it loads, which stops a dependency cycle. */
private fun load(dir: Path, seen: MutableMap<Path, KotlinModule?>, order: MutableList<KotlinModule>): KotlinModule? {
	if (dir in seen) return seen[dir]
	seen[dir] = null
	val yaml = dir.resolve("module.yaml")
	require(Files.isRegularFile(yaml)) { "$dir has no module.yaml" }
	val dependencies = relativeDependencies(yaml).mapNotNull { load(dir.resolve(it).normalize(), seen, order) }
	return KotlinModule(dir, dependencies).also {
		seen[dir] = it
		order += it
	}
}

private fun relativeDependencies(yaml: Path): List<String> {
	var inDependencies = false
	return Files.readAllLines(yaml).mapNotNull { line ->
		if (line.isNotBlank() && !line[0].isWhitespace() && line[0] != '#') {
			inDependencies = DEPENDENCIES_KEY.matches(line)
			null
		} else if (inDependencies) RELATIVE_DEPENDENCY.find(line)?.groupValues?.get(1)
		else null
	}
}
