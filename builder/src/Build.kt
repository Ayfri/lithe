package io.github.ayfri.lithe.builder

import java.nio.file.Path
import kotlin.time.measureTimedValue

/**
 * The outcome of one build, [log] is what the browser overlay shows when it failed. [served] are the served files it changed, null when it doesn't tell.
 */
data class BuildResult(val ok: Boolean, val log: String, val millis: Long, val served: Set<Path>? = null)

/**
 * Runs [steps] with a fresh log and times them. An [IllegalStateException], which the checks of a build throw, fails the build with its message. Any
 * other [Exception] and a [StackOverflowError] fail it with their whole stack trace, so a build that throws shows in the log instead of ending the
 * watcher. The other errors, such as an [OutOfMemoryError], go on: the JVM can't be trusted after them.
 */
fun buildResult(steps: context(StringBuilder) () -> Boolean): BuildResult {
	val log = StringBuilder()
	val (ok, duration) = measureTimedValue {
		try {
			steps(log)
		} catch (e: IllegalStateException) {
			log.appendLine(e.message)
			false
		} catch (e: Throwable) {
			if (e !is Exception && e !is StackOverflowError) throw e
			log.appendLine(e.stackTraceToString())
			false
		}
	}
	return BuildResult(ok, log.toString().trim(), duration.inWholeMilliseconds)
}

/** Runs [block] and writes how long the [phase] took to the build log. */
context(log: StringBuilder)
inline fun <T> timed(phase: String, block: () -> T): T {
	val (value, duration) = measureTimedValue(block)
	log.appendLine("$phase: ${duration.inWholeMilliseconds} ms")
	return value
}

/** Turns the sources into what the server serves. The watcher thread runs builds one at a time. */
fun interface Build {
	fun run(): BuildResult

	/** Serves the edit of the [changed] files without a build when it can, and tells whether it did. */
	fun serve(changed: Set<Path>) = false

	/** Called when the server closes. */
	fun destroy() {}
}
