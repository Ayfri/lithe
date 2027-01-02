package io.github.ayfri.lithe.compiler

/**
 * What a `@Suppress("unused-prop")` silences: the warnings called one of [rules] that start in [span], the whole file when that is null, for
 * `@file:Suppress`.
 */
data class Suppression(val rules: Set<String>, val span: Span?) {
	fun silences(diagnostic: Diagnostic) = diagnostic.warning && diagnostic.code?.id in rules && (span == null || diagnostic.span.start in span.start..<span.end)
}

/** Reads the `@Suppress("...")` and `@file:Suppress("...")` of a file, which hold names of warnings, see [DiagnosticCode]. */
internal class SuppressReader(private val text: String, private val scanner: KotlinScanner, private val diagnostics: Diagnostics) {
	/** An annotation that takes [span], the warnings of Lithe it names and the [others], which are the ones of Kotlin. */
	class Annotation(val file: Boolean, val rules: Set<String>, val others: List<String>, val span: Span)

	/** The annotation that starts at [at], or null when there is none or its parenthesis never closes, which is reported. */
	fun read(at: Int): Annotation? {
		val match = START.matchAt(text, at) ?: return null
		val open = match.range.last
		val close = scanner.closing(open).takeIf { it >= 0 } ?: return null
		val names = ArrayList<String>()
		for (argument in scanner.splitTopLevel(Span(open + 1, close), ',')) {
			val written = scanner.trim(argument)
			if (written.start >= written.end) continue
			val name = NAME.matchEntire(text.at(written))?.groupValues?.get(1)
			if (name == null) diagnostics.error(written, "`@Suppress` takes the names of warnings as text, `@Suppress(\"unused-prop\")`")
			else names += name
			/** The warnings of Kotlin are written in capitals, so any other name is meant for Lithe. */
			if (name != null && name !in RULES && name != name.uppercase()) {
				val write = closest(name, RULES)?.let { ", write `$it`" } ?: ", each one ends with its name"
				diagnostics.warning(written, "no warning is called `$name`$write", DiagnosticCode.UnknownWarning)
			}
		}
		val (rules, others) = names.partition { it in RULES }
		return Annotation(match.groupValues[1].isNotEmpty(), rules.toSet(), others, Span(at, close + 1))
	}

	companion object {
		private val START = Regex("@(file:)?Suppress[ \\t]*\\(")
		private val NAME = Regex("\"([^\"\\\\$]*)\"")
		private val RULES = DiagnosticCode.entries.map { it.id }
	}
}

/** The one of [names] close enough to [written] to be what was meant. */
internal fun closest(written: String, names: Collection<String>): String? {
	val (first, second) = names.map { it to distance(written, it) }.sortedBy { it.second }
	return first.first.takeIf { first.second <= 2 && second.second > first.second }
}

/** How many letters to add, remove, change or swap to turn [a] into [b]. */
private fun distance(a: String, b: String): Int {
	val table = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
	for (i in 1..a.length) for (j in 1..b.length) {
		val changed = table[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
		table[i][j] = minOf(table[i - 1][j] + 1, table[i][j - 1] + 1, changed)
		if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) table[i][j] = minOf(table[i][j], table[i - 2][j - 2] + 1)
	}
	return table[a.length][b.length]
}
