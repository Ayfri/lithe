package io.github.ayfri.lithe.compiler

/** A half-open range of offsets in [LitheSource.content]. */
data class Span(val start: Int, val end: Int)

data class Position(val line: Int, val column: Int)

/** What a warning is about: [id] is the name that `@Suppress` silences it by, and what a language server gives the editors that offer a fix for it. */
enum class DiagnosticCode(val id: String) {
	BracesInValue("braces-in-value"),
	ClickWithoutKeyboard("click-without-keyboard"),
	ComputedOnce("computed-once"),
	EffectReadsLater("effect-reads-later"),
	FieldWithoutLabel("field-without-label"),
	HiddenButFocusable("hidden-but-focusable"),
	IframeWithoutTitle("iframe-without-title"),
	ImageWithoutAlt("image-without-alt"),
	NewUniqueId("new-unique-id"),
	NothingToRead("nothing-to-read"),
	PositiveTabindex("positive-tabindex"),
	SkippedHeading("skipped-heading"),
	UnknownAriaAttribute("unknown-aria-attribute"),
	UnknownEvent("unknown-event"),
	UnknownRole("unknown-role"),
	UnknownWarning("unknown-warning"),
	UnusedDeclaration("unused-declaration"),
	UnusedProp("unused-prop"),
	UnusedSelector("unused-selector"),
	UnwrittenState("unwritten-state"),
}

/**
 * An error, or a warning that doesn't stop the compilation, at [span] of [source], printed `src/Counter.lithe:3:12: message`. Every warning has a [code],
 * printed after it: `warning: message [unused-prop]`.
 */
data class Diagnostic(val source: LitheSource, val span: Span, val message: String, val warning: Boolean = false, val code: DiagnosticCode? = null) {
	override fun toString() = source.position(span.start).let { "${source.id}:${it.line}:${it.column}: ${if (warning) "warning: " else ""}$message${code?.let { " [${it.id}]" }.orEmpty()}" }
}

/** Collects the diagnostics of every compiler phase, parsing continues after an error so one run reports several of them. */
class Diagnostics(private val source: LitheSource) {
	private val diagnostics = ArrayList<Diagnostic>()

	/** All errors and warnings in source order. */
	val list get() = diagnostics.sortedBy { it.span.start }

	val hasErrors get() = diagnostics.any { !it.warning }

	fun error(span: Span, message: String) = add(Diagnostic(source, span, message))

	fun warning(span: Span, message: String, code: DiagnosticCode) = add(Diagnostic(source, span, message, warning = true, code))

	fun add(diagnostic: Diagnostic) {
		if (diagnostic !in diagnostics) diagnostics += diagnostic
	}
}
