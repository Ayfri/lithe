package io.github.ayfri.lithe.compiler

/** Writes indented Kotlin. The lines of a multi-line fragment after its first one keep their own indentation, raw strings must not move. */
internal class KotlinWriter {
	private val out = StringBuilder()
	private var depth = 0

	fun line(text: String = "") {
		if (text.isNotEmpty()) repeat(depth) { out.append('\t') }
		out.append(text).append('\n')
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

private val KEYWORDS = setOf(
	"as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is", "null", "object", "package", "return", "super",
	"this", "throw", "true", "try", "typealias", "typeof", "val", "var", "when", "while",
)

/** A name as a Kotlin identifier, hard keywords get backticks. */
internal fun identifier(name: String) = if (name in KEYWORDS) "`$name`" else name
