package io.github.ayfri.lithe.compiler

/** A position in [text] that parsers move forward, errors go to [diagnostics]. */
open class Cursor(protected val text: String, protected val diagnostics: Diagnostics) {
	var pos = 0

	val atEnd get() = pos >= text.length

	/** The character [offset] places ahead, `\u0000` past the end. */
	fun peek(offset: Int = 0) = text.getOrElse(pos + offset) { '\u0000' }

	fun startsWith(prefix: String, ignoreCase: Boolean = false) = text.startsWith(prefix, pos, ignoreCase)

	fun skipWhitespace() {
		while (!atEnd && text[pos].isWhitespace()) pos++
	}

	/** Moves past [char], or reports it as missing and stays. */
	fun expect(char: Char): Boolean {
		val found = peek() == char
		if (found) pos++ else error(Span(pos, pos), "expected `$char`")
		return found
	}

	fun error(span: Span, message: String) = diagnostics.error(span, message)
}
