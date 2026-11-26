package io.github.ayfri.lithe.devserver

import java.nio.file.Path

/**
 * Runs the toolchain wrapper in [workDir]: the wrapper finds the project from its working directory. The output is decoded as UTF-8 because the
 * default `Process` reader uses the native code page, which garbles the box characters of toolchain messages on Windows.
 */
class Toolchain(private val wrapper: Path, private val workDir: Path) {
	@Volatile
	private var current: Process? = null

	fun run(vararg args: String): BuildResult {
		val start = System.nanoTime()
		val process = ProcessBuilder(wrapper.toString(), *args).directory(workDir.toFile()).redirectErrorStream(true).start()
		/** The child gets no input, so it cannot read or wait on the terminal of the server. */
		process.outputStream.close()
		current = process
		try {
			val log = process.inputReader(Charsets.UTF_8).readText()
			return BuildResult(process.waitFor() == 0, ANSI.replace(log, "").trim(), (System.nanoTime() - start) / 1_000_000)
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
