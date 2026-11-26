package io.github.ayfri.lithe.compiler

import io.github.ayfri.lithe.compiler.KotlinScanner.Companion.isIdentifierStart

/** A piece of CSS: text that can be minified, a quoted string kept as written, or Kotlin values from `$name` or `${a, b}`. */
internal sealed interface CssPiece {
	data class Text(val value: String) : CssPiece
	data class Quoted(val value: String) : CssPiece
	data class Value(val items: List<Kotlin>, val quoted: Boolean, val span: Span) : CssPiece
}

internal sealed interface CssItem {
	val span: Span

	/** A rule or an at-rule with a block. */
	data class Rule(val prelude: List<CssPiece>, val items: List<CssItem>, override val span: Span) : CssItem

	/** A declaration, or an at-rule without a block like `@import url(a.css)`. */
	data class Statement(val pieces: List<CssPiece>, override val span: Span) : CssItem
}

/** Reads the CSS of a style block into rules and statements, comments dropped. It checks structure only, the browser checks the rest. */
internal class CssParser(private val text: String, private val scanner: KotlinScanner, private val diagnostics: Diagnostics, content: Span) {
	private var pos = content.start
	private val end = content.end

	fun parse(): List<CssItem> = items(nested = false)

	private fun items(nested: Boolean): List<CssItem> {
		val items = ArrayList<CssItem>()
		while (true) {
			skipBlank()
			if (pos >= end) {
				if (nested) diagnostics.error(Span(end - 1, end), "a `{` of the style block is never closed")
				return items
			}
			if (text[pos] == '}') {
				pos++
				if (nested) return items
				diagnostics.error(Span(pos - 1, pos), "stray `}` in the style block")
				continue
			}
			val start = pos
			val pieces = pieces()
			val terminator = text.getOrNull(pos).takeIf { pos < end }
			if (terminator == '{') {
				pos++
				items += CssItem.Rule(pieces, items(nested = true), Span(start, pos))
			} else {
				if (terminator == ';') pos++
				if (pieces.isNotEmpty()) items += CssItem.Statement(pieces, Span(start, pos))
			}
		}
	}

	private fun skipBlank() {
		while (pos < end) {
			if (text[pos].isWhitespace() || text[pos] == ';') pos++
			else if (text.startsWith("/*", pos)) skipComment()
			else return
		}
	}

	private fun skipComment() {
		val close = text.indexOf("*/", pos + 2)
		pos = if (close < 0 || close + 2 > end) end else close + 2
	}

	/** Up to the next `;`, `{` or `}` outside parentheses, strings and `${...}`. */
	private fun pieces(): List<CssPiece> {
		val pieces = ArrayList<CssPiece>()
		val buffer = StringBuilder()
		var depth = 0
		fun flush() {
			if (buffer.isNotEmpty()) pieces += CssPiece.Text(buffer.toString())
			buffer.clear()
		}
		while (pos < end) {
			val char = text[pos]
			when {
				text.startsWith("/*", pos) -> {
					skipComment()
					buffer.append(' ')
				}
				char == '"' || char == '\'' -> {
					flush()
					quoted(char, pieces)
				}
				char == '\\' -> {
					buffer.append(text, pos, minOf(pos + 2, end))
					pos += 2
				}
				startsValue() -> {
					flush()
					pieces += value(quoted = false) ?: break
				}
				depth == 0 && (char == ';' || char == '{' || char == '}') -> break
				else -> {
					if (char == '(' || char == '[') depth++
					if (char == ')' || char == ']') depth--
					buffer.append(char)
					pos++
				}
			}
		}
		flush()
		return pieces
	}

	private fun quoted(quote: Char, pieces: MutableList<CssPiece>) {
		val buffer = StringBuilder().append(quote)
		pos++
		while (pos < end && text[pos] != quote && text[pos] != '\n') {
			when {
				text[pos] == '\\' -> {
					buffer.append(text, pos, minOf(pos + 2, end))
					pos += 2
				}
				startsValue() -> {
					if (buffer.isNotEmpty()) pieces += CssPiece.Quoted(buffer.toString())
					buffer.clear()
					pieces += value(quoted = true) ?: return
				}
				else -> buffer.append(text[pos++])
			}
		}
		if (pos < end && text[pos] == quote) buffer.append(text[pos++]) else diagnostics.error(Span(pos - 1, pos), "a string of the style block is never closed")
		pieces += CssPiece.Quoted(buffer.toString())
	}

	/** `$` followed by a name or `{`, any other `$` is text like in `[href$=".pdf"]`. */
	private fun startsValue() = text[pos] == '$' && pos + 1 < end && (text[pos + 1] == '{' || isIdentifierStart(text[pos + 1]))

	private fun value(quoted: Boolean): CssPiece.Value? {
		val start = pos
		if (text[pos + 1] != '{') {
			val nameEnd = scanner.identifierEnd(pos + 1)
			pos = nameEnd
			return CssPiece.Value(listOf(Kotlin(text.substring(start + 1, nameEnd), Span(start + 1, nameEnd))), quoted, Span(start, pos))
		}
		val close = scanner.closing(pos + 1)
		if (close < 0) {
			pos = end
			return null
		}
		pos = close + 1
		val items = scanner.splitTopLevel(Span(start + 2, close), ',').filter { it.start < it.end }.map { Kotlin(text.substring(it.start, it.end), it) }
		return CssPiece.Value(items, quoted, Span(start, pos))
	}
}
