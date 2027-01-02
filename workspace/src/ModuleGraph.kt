package io.github.ayfri.lithe.workspace

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension

/**
 * A project module as the builds see it: its sources and the sibling modules it lists by relative path under `dependencies:`. A Gradle project is one too,
 * for the language server, with the `.lithe` files the Gradle plugin compiles: the builds of Lithe only take modules of the toolchain.
 */
class KotlinModule(val dir: Path, val dependencies: List<KotlinModule>) {
	val name = dir.fileName.toString()

	val gradle = !Files.isRegularFile(dir.resolve("module.yaml"))
	private val yaml = if (gradle) "" else Files.readString(dir.resolve("module.yaml"))

	/**
	 * A Gradle project whose components render on a server: the Gradle plugin compiles the `.lithe` files of its `src/commonMain/kotlin` for the JVM and
	 * the browser, and writes the Kotlin of the browser to `build/generated/lithe/server/js`.
	 */
	val server = gradle && dir.resolve("src/commonMain/kotlin").let { common ->
		Files.isDirectory(common) && Files.walk(common).use { files -> files.anyMatch { it.extension == "lithe" } }
	}

	/** The warnings that `lithe { suppress(...) }` leaves out in a Gradle project, which its last build wrote. */
	val suppressed: Set<String> by lazy {
		val file = dir.resolve("build/generated/lithe").resolve(if (server) "server/suppressed.txt" else "suppressed.txt")
		if (gradle && Files.isRegularFile(file)) Files.readAllLines(file).toSet() else emptySet()
	}

	/** Where the `.lithe` files are, whose path below gives their package: `src`, or in a Gradle project `src/jsMain/kotlin`, `src/commonMain/kotlin` for a [server]. */
	val litheRoot: Path = dir.resolve(if (!gradle) "src" else if (server) "src/commonMain/kotlin" else "src/jsMain/kotlin")

	/** A `kmp/` product keeps its shared code in `src` and platform code in `src@js` or `src@jvm`, any other product compiles `src` and `src@js` as one. */
	private val multiplatform = "kmp/" in yaml
	val compose = COMPOSE.containsMatchIn(yaml)

	/** The classes of the module can be `@Serializable`, which the props of an island need when they are not plain data. */
	val serialization = SERIALIZATION.containsMatchIn(yaml)

	/** The module file and the templates it applies. */
	val settings: List<Path> = if (gradle) emptyList()
	else dir.resolve("module.yaml").let { file -> listOf(file) + relativeEntries(file, APPLY_KEY).map { dir.resolve(it).normalize() } }

	/** Listed on every access: files are added and removed while the server runs. */
	fun sources(platform: String) =
		if (gradle) kotlinFiles(dir.resolve("src/commonMain/kotlin")) + kotlinFiles(dir.resolve("src/${platform}Main/kotlin"))
		else kotlinFiles(dir.resolve("src")) + kotlinFiles(dir.resolve("src@$platform"))

	/** The compiler arguments that tell which sources are shared between the platforms. */
	val multiplatformArguments
		get() = if (!multiplatform) emptyList() else listOf("-Xmulti-platform", "-Xcommon-sources=" + kotlinFiles(dir.resolve("src")).joinToString(","))

	/**
	 * Changes when a JavaScript source, one of the [generated] ones or a settings file changes: the dev build recompiles the module when it differs from
	 * the last compiled one.
	 */
	fun stamp(generated: List<Path> = emptyList()) =
		(sources("js") + generated + settings).map { "$it ${Files.getLastModifiedTime(it).toMillis()} ${Files.size(it)}" }

	private companion object {
		val COMPOSE = Regex("""(?m)^\s*compose:\s*(enabled|\n\s+enabled:\s*true)\s*$""")
		val SERIALIZATION = Regex("""(?m)^\s*serialization:\s*(enabled|json|\n\s+engine:\s*json)\s*$""")
	}
}

/** The files under [dir] sorted by path, none when it doesn't exist. */
fun filesUnder(dir: Path): List<Path> =
	if (Files.isDirectory(dir)) Files.walk(dir).use { files -> files.filter(Files::isRegularFile).sorted().toList() } else emptyList()

private fun kotlinFiles(dir: Path) = filesUnder(dir).filter { it.extension == "kt" }

private val APPLY_KEY = Regex("""apply:\s*""")
private val DEPENDENCIES_KEY = Regex("""dependencies(@\w+)?:\s*""")
private val RELATIVE_ENTRY = Regex("""^\s+-\s+(\.\.?/[^\s:#]+)""")

/**
 * The module in [moduleDir] and, recursively, the modules it lists by relative path (`- ../../runtime`), dependencies first and [moduleDir] last. It is a
 * line scan of `module.yaml`, not a YAML parser, which is enough for that list.
 */
fun loadModules(moduleDir: Path): List<KotlinModule> =
	if (isGradleProject(moduleDir)) listOf(KotlinModule(moduleDir, emptyList())) else mutableListOf<KotlinModule>().also { load(moduleDir, mutableMapOf(), it) }

/** Whether [dir] is a module: a module of the toolchain, or a Gradle project, whose dependencies on other projects aren't read. */
fun isModule(dir: Path) = Files.isRegularFile(dir.resolve("module.yaml")) || isGradleProject(dir)

private fun isGradleProject(dir: Path) =
	!Files.isRegularFile(dir.resolve("module.yaml")) && (Files.isRegularFile(dir.resolve("build.gradle.kts")) || Files.isRegularFile(dir.resolve("build.gradle")))

/** [seen] maps a directory to its module, or to null while it loads, which stops a dependency cycle. */
private fun load(dir: Path, seen: MutableMap<Path, KotlinModule?>, order: MutableList<KotlinModule>): KotlinModule? {
	if (dir in seen) return seen[dir]
	seen[dir] = null
	val yaml = dir.resolve("module.yaml")
	require(Files.isRegularFile(yaml)) { "$dir has no module.yaml" }
	val dependencies = relativeEntries(yaml, DEPENDENCIES_KEY).mapNotNull { load(dir.resolve(it).normalize(), seen, order) }
	return KotlinModule(dir, dependencies).also {
		seen[dir] = it
		order += it
	}
}

/** The relative paths listed under every top-level [key] of a YAML file. */
private fun relativeEntries(yaml: Path, key: Regex): List<String> {
	var inList = false
	return Files.readAllLines(yaml).mapNotNull { line ->
		if (line.isNotBlank() && !line[0].isWhitespace() && line[0] != '#') {
			inList = key.matches(line)
			null
		} else if (inList) RELATIVE_ENTRY.find(line)?.groupValues?.get(1)
		else null
	}
}
