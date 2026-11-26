package io.github.ayfri.lithe.devserver

import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * What the dev server serves, watches and runs. [build] and [moduleDir] are null in static mode (no `--module`): files are served and changes are
 * pushed, nothing is rebuilt. [roots] are searched in order, the first one with the requested file wins. [host] is bracketed when it is an IPv6 address.
 */
data class DevServerOptions(
	val roots: List<Path>,
	val watch: List<Path>,
	val build: List<String>?,
	val projectDir: Path,
	val moduleDir: Path?,
	val host: String,
	val port: Int,
	val debounce: Duration,
) {
	companion object {
		val USAGE = """
			Usage: devserver (--module <dir> | --root <dir>) [options]

			  --module <dir>     Module to build and serve, its name is the last path segment
			  --root <dir>       Directory to serve, repeatable, first match wins (default with --module: its resources, then its web output)
			  --watch <dir>      Extra directory to watch, repeatable (default: the module and the modules it depends on by relative path, or the roots)
			  --project <dir>    Project directory holding the kotlin wrapper (default: current directory)
			  --host <host>      Address to bind (default: 127.0.0.1)
			  --port <port>      Port, 0 picks a free one (default: 8080)
			  --debounce <ms>    Quiet time before a batch of changes is handled (default: 50)

			Paths are relative to --project.
		""".trimIndent()

		private val REPEATABLE = setOf("--root", "--watch")
		private val SINGLE = setOf("--module", "--project", "--host", "--port", "--debounce")

		/** Throws [IllegalArgumentException] with a user-facing message on any invalid option. */
		fun parse(args: List<String>, workDir: Path): DevServerOptions {
			val flags = mutableMapOf<String, MutableList<String>>()
			val iterator = args.iterator()
			while (iterator.hasNext()) {
				val name = iterator.next()
				require(name in REPEATABLE || name in SINGLE) { "Unknown option: $name" }
				val value = if (iterator.hasNext()) iterator.next() else null
				require(value != null && !value.startsWith("--")) { "Missing value for $name" }
				flags.getOrPut(name, ::mutableListOf) += value
			}
			for (name in SINGLE) require((flags[name]?.size ?: 0) <= 1) { "$name given more than once" }

			val projectDir = flags["--project"]?.let { workDir.resolve(it.single()).normalize() } ?: workDir
			fun path(value: String) = projectDir.resolve(value).normalize()
			fun number(name: String, default: Long, max: Long) = flags[name]?.single()?.let { text ->
				requireNotNull(text.toLongOrNull()?.takeIf { it in 0..max }) { "$name must be a number from 0 to $max, got $text" }
			} ?: default

			val moduleDir = flags["--module"]?.let { path(it.single()) }
			val build = moduleDir?.let {
				val wrapper = projectDir.resolve(if (System.getProperty("os.name").startsWith("Windows")) "kotlin.bat" else "kotlin")
				require(Files.isRegularFile(wrapper)) { "No kotlin wrapper in $projectDir, pass --project" }
				listOf(wrapper.toString(), "task", ":${it.fileName}:linkJs")
			}
			/** The web output is a toolchain-internal path, measured on toolchain 0.14.1: --root overrides it when it moves. */
			val moduleRoots = moduleDir?.let {
				listOf(it.resolve("resources"), projectDir.resolve("build/artifacts/CompiledWebArtifact/${it.fileName}jsrelease/kotlin-output"))
			}
			val roots = flags["--root"].orEmpty().map(::path).ifEmpty { requireNotNull(moduleRoots) { "Pass --module or --root" } }
			val watch = (moduleDir?.let(::moduleDirs) ?: roots).toList() + flags["--watch"].orEmpty().map(::path)
			watch.forEach { require(Files.isDirectory(it)) { "Cannot watch $it, not a directory" } }

			return DevServerOptions(
				roots = roots,
				watch = watch,
				build = build,
				projectDir = projectDir,
				moduleDir = moduleDir,
				host = bracketed(flags["--host"]?.single() ?: "127.0.0.1"),
				port = number("--port", 8080, 65535).toInt(),
				debounce = number("--debounce", 50, 60_000).milliseconds,
			)
		}
	}
}

/** An IPv6 address needs its brackets in a URL and in the `Host` header: `::1` becomes `[::1]`. */
internal fun bracketed(host: String) = if (':' in host && !host.startsWith("[")) "[$host]" else host

private val DEPENDENCIES_KEY = Regex("""dependencies(@\w+)?:\s*""")
private val RELATIVE_DEPENDENCY = Regex("""^\s+-\s+(\.\.?/[^\s:#]+)""")

/**
 * The module directory and, recursively, the directories of the modules it lists under `dependencies:` by relative path (`- ../../runtime`), so that
 * editing a dependency rebuilds the app. It is a line scan of `module.yaml`, not a YAML parser, which is enough for that list.
 */
internal fun moduleDirs(moduleDir: Path): Set<Path> = linkedSetOf<Path>().also { collectModules(moduleDir, it) }

private fun collectModules(dir: Path, seen: MutableSet<Path>) {
	if (!seen.add(dir)) return
	val yaml = dir.resolve("module.yaml")
	if (!Files.isRegularFile(yaml)) return
	var inDependencies = false
	for (line in Files.readAllLines(yaml)) {
		if (line.isNotBlank() && !line[0].isWhitespace() && line[0] != '#') inDependencies = DEPENDENCIES_KEY.matches(line)
		else if (inDependencies) RELATIVE_DEPENDENCY.find(line)?.let { collectModules(dir.resolve(it.groupValues[1]).normalize(), seen) }
	}
}
