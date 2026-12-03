package io.github.ayfri.lithe.builder

import io.github.ayfri.lithe.workspace.BuildCache
import java.nio.file.Path
import kotlin.time.TimeSource

/** The wrapper script of the toolchain project in [projectDir]. */
fun toolchainWrapper(projectDir: Path): Path =
	projectDir.resolve(if (System.getProperty("os.name").startsWith("Windows")) "kotlin.bat" else "kotlin")

/**
 * The shared cache directory of the toolchain, the default of its `--shared-cache-dir`. Only the Windows location is verified (it is the one printed by
 * `kotlin --help`), the macOS and Linux ones follow the platform conventions and `--toolchain-cache` overrides them.
 */
fun defaultToolchainCache(): Path {
	val os = System.getProperty("os.name")
	val home = Path.of(System.getProperty("user.home"))
	return when {
		os.startsWith("Windows") -> Path.of(System.getenv("LOCALAPPDATA") ?: home.resolve("AppData/Local").toString(), "JetBrains/Kotlin")
		os.startsWith("Mac") -> home.resolve("Library/Caches/JetBrains/Kotlin")
		else -> Path.of(System.getenv("XDG_CACHE_HOME") ?: home.resolve(".cache").toString(), "JetBrains/Kotlin")
	}
}

/**
 * Runs the toolchain wrapper in [workDir]: the wrapper finds the project from its working directory. The output is decoded as UTF-8 because the
 * default `Process` reader uses the native code page, which garbles the box characters of toolchain messages on Windows.
 */
class Toolchain(val wrapper: Path, val workDir: Path) {
	/** Shared by every build of the project. */
	val cache = BuildCache(workDir.resolve("build/lithe-cache"))

	@Volatile
	private var current: Process? = null

	/** One command at a time: the two platforms of a site resolve their libraries side by side, and [destroy] stops the one that runs. */
	@Synchronized
	fun run(vararg args: String): BuildResult {
		val start = TimeSource.Monotonic.markNow()
		val process = ProcessBuilder(wrapper.toString(), *args).directory(workDir.toFile()).redirectErrorStream(true).start()
		/** The child gets no input, so it cannot read or wait on the terminal of the server. */
		process.outputStream.close()
		current = process
		try {
			val log = process.inputReader(Charsets.UTF_8).readText()
			return BuildResult(process.waitFor() == 0, ANSI.replace(log, "").trim(), start.elapsedNow().inWholeMilliseconds)
		} finally {
			current = null
		}
	}

	/** Stops the running command and its children: the wrapper starts the toolchain JVM as a child, which would outlive the wrapper alone. */
	fun destroy() {
		val process = current ?: return
		val children = process.descendants().toList()
		process.destroy()
		children.forEach(ProcessHandle::destroy)
	}

	private companion object {
		val ANSI = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
	}
}
