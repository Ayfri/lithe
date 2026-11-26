package io.github.ayfri.lithe.devserver

/** The outcome of one build, [log] is what the browser overlay shows when it failed. */
data class BuildResult(val ok: Boolean, val log: String, val millis: Long)

/** Turns the sources into what the server serves. The watcher thread runs builds one at a time. */
fun interface Build {
	fun run(): BuildResult

	/** Called when the server closes. */
	fun destroy() {}
}
