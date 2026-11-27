package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.KotlinScanner.Companion.isIdentifierPart
import io.github.ayfri.lithe.compiler.KotlinScanner.Companion.isIdentifierStart
import io.github.ayfri.lithe.compiler.Span

internal enum class LexKind { Identifier, Keyword, Number, Text, Comment, Symbol, Annotation, Newline }

/** One piece of Kotlin code. A string with templates gives several [LexKind.Text] pieces, with the code of the templates between them. */
internal class Lexeme(val kind: LexKind, val start: Int, val end: Int, val text: String) {
	val span get() = Span(start, end)

	fun isSymbol(symbol: String) = kind == LexKind.Symbol && text == symbol

	override fun toString() = "$kind `$text`"
}

/** The hard keywords, which never name anything. Soft ones like `by` or `data` are identifiers whose role depends on where they stand. */
private val HARD_KEYWORDS = (
	"as break class continue do else false for fun if in interface is null object package return super this throw true try typealias typeof val var " +
		"when while"
	).split(' ').toSet()

/** Longest first, so that `===` isn't read as `==` and `=`. */
private val SYMBOLS = listOf(
	"===", "!==", "..<", "->", "==", "!=", "<=", ">=", "&&", "||", "?.", "?:", "::", "..", "++", "--", "+=", "-=", "*=", "/=", "%=", "!!",
)

/** The pieces of the code of [span]. What never ends, in a file being written, runs to the end of the span. */
internal fun lex(content: String, span: Span): List<Lexeme> = Lexer(content, span.end).also { it.code(span.start, closing = false) }.found

private class Lexer(private val content: String, private val end: Int) {
	val found = ArrayList<Lexeme>()

	private fun add(kind: LexKind, from: Int, to: Int) {
		if (to > from) found += Lexeme(kind, from, to, content.substring(from, to))
	}

	private fun startsWith(prefix: String, at: Int) = at + prefix.length <= end && content.startsWith(prefix, at)

	private fun identifierEnd(from: Int): Int {
		var at = from
		while (at < end && isIdentifierPart(content[at])) at++
		return at
	}

	/** Reads code from [from], up to the `}` that closes a template when [closing], and returns where it stopped. */
	fun code(from: Int, closing: Boolean): Int {
		var at = from
		var braces = 0
		while (at < end) {
			val char = content[at]
			when {
				char == '\n' -> add(LexKind.Newline, at, ++at)
				char.isWhitespace() -> at++
				startsWith("//", at) -> {
					val stop = content.indexOf('\n', at).let { if (it < 0 || it > end) end else it }
					add(LexKind.Comment, at, stop)
					at = stop
				}
				startsWith("/*", at) -> {
					val stop = commentEnd(at)
					add(LexKind.Comment, at, stop)
					at = stop
				}
				char == '"' -> at = string(at, raw = startsWith("\"\"\"", at))
				char == '\'' -> {
					val close = content.indexOf('\'', at + if (content.getOrNull(at + 1) == '\\') 3 else 2)
					val line = content.indexOf('\n', at).let { if (it < 0) end else it }
					val stop = if (close < 0 || close >= minOf(line, end)) minOf(line, end) else close + 1
					add(LexKind.Text, at, stop)
					at = stop
				}
				char == '`' -> {
					val close = content.indexOf('`', at + 1).let { if (it < 0 || it >= end) end else it + 1 }
					add(LexKind.Identifier, at, close)
					at = close
				}
				char.isDigit() -> {
					var stop = at + 1
					while (stop < end && (isIdentifierPart(content[stop]) || content[stop] == '.' && content.getOrNull(stop + 1)?.isDigit() == true)) stop++
					add(LexKind.Number, at, stop)
					at = stop
				}
				isIdentifierStart(char) -> {
					val stop = identifierEnd(at)
					add(if (content.substring(at, stop) in HARD_KEYWORDS) LexKind.Keyword else LexKind.Identifier, at, stop)
					at = stop
				}
				/** An annotation or the label of `return@name`, with the dots of a qualified name. */
				char == '@' && at + 1 < end && isIdentifierStart(content[at + 1]) -> {
					var stop = identifierEnd(at + 1)
					while (stop + 1 < end && content[stop] == '.' && isIdentifierStart(content[stop + 1])) stop = identifierEnd(stop + 1)
					add(LexKind.Annotation, at, stop)
					at = stop
				}
				else -> {
					if (closing && char == '}' && braces == 0) return at
					if (char == '{') braces++ else if (char == '}') braces--
					val symbol = SYMBOLS.firstOrNull { startsWith(it, at) }
					val stop = at + (symbol?.length ?: 1)
					add(LexKind.Symbol, at, stop)
					at = stop
				}
			}
		}
		return at
	}

	private fun string(from: Int, raw: Boolean): Int {
		var piece = from
		var at = from + if (raw) 3 else 1
		while (at < end) {
			val char = content[at]
			when {
				!raw && char == '\\' -> at += 2
				!raw && char == '\n' -> break
				startsWith("\${", at) -> {
					add(LexKind.Text, piece, at + 2)
					piece = code(at + 2, closing = true)
					at = piece + 1
				}
				char == '$' && at + 1 < end && isIdentifierStart(content[at + 1]) -> {
					add(LexKind.Text, piece, at + 1)
					piece = identifierEnd(at + 1)
					add(LexKind.Identifier, at + 1, piece)
					at = piece
				}
				char == '"' && !raw -> {
					add(LexKind.Text, piece, at + 1)
					return at + 1
				}
				raw && startsWith("\"\"\"", at) -> {
					var stop = at + 3
					while (stop < end && content[stop] == '"') stop++
					add(LexKind.Text, piece, stop)
					return stop
				}
				else -> at++
			}
		}
		val stop = minOf(at, end)
		add(LexKind.Text, piece, stop)
		return stop
	}

	/** Kotlin block comments nest. */
	private fun commentEnd(from: Int): Int {
		var depth = 0
		var at = from
		while (at < end) {
			when {
				startsWith("/*", at) -> {
					depth++
					at += 2
				}
				startsWith("*/", at) -> {
					at += 2
					if (--depth == 0) return at
				}
				else -> at++
			}
		}
		return end
	}
}
