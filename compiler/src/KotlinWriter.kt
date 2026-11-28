package io.github.ayfri.lithe.compiler

/**
 * Writes indented Kotlin. The lines of a multi-line fragment after its first one keep their own indentation, raw strings must not move. With
 * [sourceMaps], what it writes holds the marks [mapped] reads.
 */
internal class KotlinWriter(private val sourceMaps: Boolean) {
	private val out = StringBuilder()
	private var depth = 0
	/** The offset of the source the lines written now come from. */
	private var origin = 0

	fun line(text: String = "") {
		if (text.isNotEmpty()) repeat(depth) { out.append('\t') }
		out.append(origin(origin)).append(text).append('\n')
	}

	/** [code] as the one the source holds at [offset]. */
	fun copied(code: String, offset: Int) = if (sourceMaps) mark(code, offset) else code

	/** What starts a line that comes from the source at [offset]. */
	fun origin(offset: Int) = if (sourceMaps) originMark(offset) else ""

	/** Runs [body], whose lines come from the source at [offset]. */
	fun from(offset: Int, body: () -> Unit) {
		val outer = origin
		origin = offset
		body()
		origin = outer
	}

	/** Where the next line goes, to [insert] there what is only known once more is written. */
	val position get() = out.length

	/** Writes [lines] at [position], taken at the current depth. */
	fun insert(position: Int, lines: List<String>) {
		if (lines.isNotEmpty()) out.insert(position, lines.joinToString("") { "\t".repeat(depth) + origin(origin) + it + "\n" })
	}

	fun block(open: String, close: String = "}", body: () -> Unit) {
		line(open)
		indented(body)
		line(close)
	}

	fun indented(body: () -> Unit) {
		depth++
		body()
		depth--
	}

	override fun toString() = out.toString()
}

/** The text as a Kotlin string literal. */
internal fun literal(text: String) = "\"${escapeKotlin(text)}\""

/** The text escaped for the inside of a Kotlin string, templates included. */
internal fun escapeKotlin(text: String) = buildString {
	for (char in text) when (char) {
		'\\' -> append("\\\\")
		'"' -> append("\\\"")
		'$' -> append("\\$")
		'\n' -> append("\\n")
		'\r' -> append("\\r")
		'\t' -> append("\\t")
		else -> if (char < ' ') append("\\u").append(char.code.toString(16).padStart(4, '0')) else append(char)
	}
}

/** The hard keywords, which never name anything. Soft ones like `by` or `data` are identifiers whose role depends on where they stand. */
internal val HARD_KEYWORDS = (
	"as break class continue do else false for fun if in interface is null object package return super this throw true try typealias typeof val var " +
		"when while"
	).split(' ').toSet()

/** A name as a Kotlin identifier, hard keywords get backticks. */
internal fun identifier(name: String) = if (name in HARD_KEYWORDS) "`$name`" else name
