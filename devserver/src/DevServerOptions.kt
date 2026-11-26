package io.github.ayfri.lithe.devserver

import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * What the dev server serves and watches. [moduleDir] is null in static mode (no `--module`): files are served and changes are pushed, nothing is
 * rebuilt. [roots] are searched in order, the first one with the requested file wins. [wrapper] and [toolchainCache] (the shared cache of the toolchain)
 * are only used to build [moduleDir]. [host] is bracketed when it is an IPv6 address.
 */
data class DevServerOptions(
	val roots: List<Path>,
	val watch: List<Path>,
	val projectDir: Path,
	val moduleDir: Path?,
	val wrapper: Path,
	val toolchainCache: Path,
	val host: String,
	val port: Int,
	val debounce: Duration,
) {
	companion object {
		val USAGE = """
			Usage: devserver (--module <dir> | --root <dir>) [options]

			  --module <dir>     Module to build and serve, its name is the last path segment
			  --root <dir>       Directory to serve, repeatable, first match wins (default with --module: its resources, then its build output)
			  --watch <dir>      Extra directory to watch, repeatable (default: the module and the modules it depends on by relative path, or the roots)
			  --project <dir>    Project directory holding the kotlin wrapper (default: current directory)
			  --toolchain-cache <dir>
			                     Shared cache of the toolchain, where the library klibs are (default: the toolchain's own default location)
			  --host <host>      Address to bind (default: 127.0.0.1)
			  --port <port>      Port, 0 picks a free one (default: 8080)
			  --debounce <ms>    Quiet time before a batch of changes is handled (default: 50)

			Paths are relative to --project.
		""".trimIndent()

		private val REPEATABLE = setOf("--root", "--watch")
		private val SINGLE = setOf("--module", "--project", "--toolchain-cache", "--host", "--port", "--debounce")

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
			val wrapper = projectDir.resolve(if (System.getProperty("os.name").startsWith("Windows")) "kotlin.bat" else "kotlin")
			if (moduleDir != null) require(Files.isRegularFile(wrapper)) { "No kotlin wrapper in $projectDir, pass --project" }
			val moduleRoots = moduleDir?.let { listOf(it.resolve("resources"), projectDir.resolve("build/lithe-dev/${it.fileName}/out")) }
			val roots = flags["--root"].orEmpty().map(::path).ifEmpty { requireNotNull(moduleRoots) { "Pass --module or --root" } }
			val watch = (moduleDir?.let { dir -> loadModules(dir).map { it.dir } } ?: roots) + flags["--watch"].orEmpty().map(::path)
			watch.forEach { require(Files.isDirectory(it)) { "Cannot watch $it, not a directory" } }

			return DevServerOptions(
				roots = roots,
				watch = watch,
				projectDir = projectDir,
				moduleDir = moduleDir,
				wrapper = wrapper,
				toolchainCache = flags["--toolchain-cache"]?.single()?.let(::path) ?: defaultToolchainCache(),
				host = bracketed(flags["--host"]?.single() ?: "127.0.0.1"),
				port = number("--port", 8080, 65535).toInt(),
				debounce = number("--debounce", 50, 60_000).milliseconds,
			)
		}
	}
}

/** An IPv6 address needs its brackets in a URL and in the `Host` header: `::1` becomes `[::1]`. */
internal fun bracketed(host: String) = if (':' in host && !host.startsWith("[")) "[$host]" else host

/**
 * The shared cache directory of the toolchain, the default of its `--shared-cache-dir`. Only the Windows location is verified (it is the one printed by
 * `kotlin --help`), the macOS and Linux ones follow the platform conventions and `--toolchain-cache` overrides them.
 */
private fun defaultToolchainCache(): Path {
	val os = System.getProperty("os.name")
	val home = Path.of(System.getProperty("user.home"))
	return when {
		os.startsWith("Windows") -> Path.of(System.getenv("LOCALAPPDATA") ?: home.resolve("AppData/Local").toString(), "JetBrains/Kotlin")
		os.startsWith("Mac") -> home.resolve("Library/Caches/JetBrains/Kotlin")
		else -> Path.of(System.getenv("XDG_CACHE_HOME") ?: home.resolve(".cache").toString(), "JetBrains/Kotlin")
	}
}
