package io.github.ayfri.lithe.devserver

import java.nio.file.Path

/** The outcome of one toolchain run, [log] is the output without ANSI escapes. */
data class BuildResult(val ok: Boolean, val log: String, val millis: Long)

/**
 * Runs the toolchain [command] in [workDir]: the wrapper finds the project from its working directory. The output is decoded as UTF-8 because the
 * default `Process` reader uses the native code page, which garbles the box characters of toolchain errors on Windows.
 */
class ToolchainBuild(private val command: List<String>, private val workDir: Path) {
	@Volatile
	private var current: Process? = null

	fun run(): BuildResult {
		val start = System.nanoTime()
		val process = ProcessBuilder(command).directory(workDir.toFile()).redirectErrorStream(true).start()
		/** The child gets no input, so it cannot read or wait on the terminal of the server. */
		process.outputStream.close()
		current = process
		try {
			val log = StringBuilder()
			process.inputReader(Charsets.UTF_8).forEachLine {
				println(it)
				log.appendLine(ANSI.replace(it, ""))
			}
			val ok = process.waitFor() == 0
			return BuildResult(ok, log.toString().trim(), (System.nanoTime() - start) / 1_000_000)
		} finally {
			current = null
		}
	}

	/** Stops the running build and its children: the wrapper starts the toolchain JVM as a child, which would outlive the wrapper alone. */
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
