package io.github.ayfri.lithe.compiler

/** A half-open range of offsets in [LitheSource.content]. */
data class Span(val start: Int, val end: Int)

data class Position(val line: Int, val column: Int)

/** An error at [span] of [source], printed `src/Counter.lithe:3:12: message`. */
data class Diagnostic(val source: LitheSource, val span: Span, val message: String) {
	override fun toString() = source.position(span.start).let { "${source.id}:${it.line}:${it.column}: $message" }
}

/** Collects the errors of every compiler phase, parsing continues after an error so one run reports several of them. */
class Diagnostics(private val source: LitheSource) {
	private val errors = ArrayList<Diagnostic>()

	/** All errors in source order. */
	val list get() = errors.sortedBy { it.span.start }

	fun error(span: Span, message: String) {
		val diagnostic = Diagnostic(source, span, message)
		if (diagnostic !in errors) errors += diagnostic
	}
}
