package io.github.ayfri.lithe.devserver

import io.github.ayfri.lithe.builder.defaultToolchainCache
import io.github.ayfri.lithe.builder.toolchainWrapper
import io.github.ayfri.lithe.workspace.loadModules
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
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
	/** Whether [moduleDir] is a static site, which is rendered from its `.lithe` components, rather than an app written in Kotlin only. */
	val site get() = moduleDir?.resolve("src/App.lithe")?.exists() == true

	companion object {
		val USAGE = """
			Usage: devserver (--module <dir> | --root <dir>) [options]

			  --module <dir>     Module to build and serve, its name is the last path segment
			  --root <dir>       Directory to serve, repeatable, first match wins (default with --module: the built site, or for a Kotlin app
			                     its resources then its build output)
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
			val wrapper = toolchainWrapper(projectDir)
			if (moduleDir != null) require(Files.isRegularFile(wrapper)) { "No kotlin wrapper in $projectDir, pass --project" }
			val given = flags["--root"].orEmpty().map(::path)
			require(moduleDir != null || given.isNotEmpty()) { "Pass --module or --root" }
			val watch = (moduleDir?.let { dir -> loadModules(dir).map { it.dir } } ?: given) + flags["--watch"].orEmpty().map(::path)
			watch.forEach { require(Files.isDirectory(it)) { "Cannot watch $it, not a directory" } }

			val options = DevServerOptions(
				roots = given,
				watch = watch,
				projectDir = projectDir,
				moduleDir = moduleDir,
				wrapper = wrapper,
				toolchainCache = flags["--toolchain-cache"]?.single()?.let(::path) ?: defaultToolchainCache(),
				host = bracketed(flags["--host"]?.single() ?: "127.0.0.1"),
				port = number("--port", 8080, 65535).toInt(),
				debounce = number("--debounce", 50, 60_000).milliseconds,
			)
			if (moduleDir == null || given.isNotEmpty()) return options
			val output = projectDir.resolve("build/lithe-dev/${moduleDir.fileName}")
			/** A site build writes the whole page, resources included, while a Kotlin app is served with its resources straight from the source. */
			return options.copy(
				roots = if (options.site) listOf(output.resolve("dist")) else listOf(moduleDir.resolve("resources"), output.resolve("out")),
			)
		}
	}
}

/** An IPv6 address needs its brackets in a URL and in the `Host` header: `::1` becomes `[::1]`. */
internal fun bracketed(host: String) = if (':' in host && !host.startsWith("[")) "[$host]" else host
