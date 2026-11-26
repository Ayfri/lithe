package io.github.ayfri.lithe.compiler

/** A half-open range of offsets in [LitheSource.content]. */
data class Span(val start: Int, val end: Int)

data class Position(val line: Int, val column: Int)

/** An error, or a warning that doesn't stop the compilation, at [span] of [source], printed `src/Counter.lithe:3:12: message`. */
data class Diagnostic(val source: LitheSource, val span: Span, val message: String, val warning: Boolean = false) {
	override fun toString() = source.position(span.start).let { "${source.id}:${it.line}:${it.column}: ${if (warning) "warning: " else ""}$message" }
}

/** Collects the diagnostics of every compiler phase, parsing continues after an error so one run reports several of them. */
class Diagnostics(private val source: LitheSource) {
	private val diagnostics = ArrayList<Diagnostic>()

	/** All errors and warnings in source order. */
	val list get() = diagnostics.sortedBy { it.span.start }

	val hasErrors get() = diagnostics.any { !it.warning }

	fun error(span: Span, message: String) = add(Diagnostic(source, span, message))

	fun warning(span: Span, message: String) = add(Diagnostic(source, span, message, warning = true))

	private fun add(diagnostic: Diagnostic) {
		if (diagnostic !in diagnostics) diagnostics += diagnostic
	}
}
