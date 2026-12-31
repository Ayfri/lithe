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

	/** A rule or an at-rule with a block, which opens at [brace]. */
	data class Rule(val prelude: List<CssPiece>, val items: List<CssItem>, override val span: Span, val brace: Int) : CssItem

	/** A declaration, or an at-rule without a block like `@import url(a.css)`. */
	data class Statement(val pieces: List<CssPiece>, override val span: Span) : CssItem
}

/** Where each selector of the list [rule] starts with is written, the comments and blanks around it aside. */
internal fun selectorSpans(text: String, scanner: KotlinScanner, rule: CssItem.Rule): List<Span> {
	/**
	 * The quote that closes the CSS string opened at [open], whose `${...}` may hold quotes. A string that isn't closed ends with its line like in
	 * [CssParser], which reports it, so a style block being typed still has one span per selector.
	 */
	fun quoteEnd(open: Int): Int {
		var pos = open + 1
		while (pos < rule.brace && text[pos] != text[open] && text[pos] != '\n') {
			if (text[pos] == '\\') pos++
			else if (text.startsWith("\${", pos)) pos = scanner.closing(pos + 1)
			pos++
		}
		return pos
	}

	val spans = ArrayList<Span>()
	var from = -1
	var to = -1
	var depth = 0
	var pos = rule.span.start
	while (pos < rule.brace) {
		val char = text[pos]
		if (text.startsWith("/*", pos)) {
			pos = text.indexOf("*/", pos + 2) + 2
			continue
		}
		if (char == ',' && depth == 0) {
			spans += Span(from, to)
			from = -1
		} else if (!char.isWhitespace()) {
			if (from < 0) from = pos
			when (char) {
				'(', '[' -> depth++
				')', ']' -> depth--
				'\\' -> pos++
				'"', '\'' -> pos = quoteEnd(pos)
				'$' -> if (text[pos + 1] == '{') pos = scanner.closing(pos + 1)
			}
			to = pos + 1
		}
		pos++
	}
	spans += Span(from, to)
	return spans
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
				val brace = pos++
				items += CssItem.Rule(pieces, items(nested = true), Span(start, pos), brace)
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
		/** Inside an unquoted `url(...)`, a `/` then a star is part of the address. */
		var url = false
		fun flush() {
			if (buffer.isNotEmpty()) pieces += CssPiece.Text(buffer.toString())
			buffer.clear()
		}
		while (pos < end) {
			val char = text[pos]
			when {
				text.startsWith("/*", pos) && !url -> {
					val before = text[pos - 1]
					while (pos < end && text.startsWith("/*", pos)) skipComment()
					/** A comment isn't a blank, `.a` and `.b` glued by one are one compound: a space only keeps two words apart. */
					if (pos < end && (isWord(before) || before == '}') && text[pos].let { isWord(it) || it == '(' || it == '$' }) buffer.append(' ')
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
					if (char == '(' && buffer.endsWith("url", ignoreCase = true)) url = UNQUOTED.matchesAt(text, pos + 1)
					if (char == ')') url = false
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

	private fun isWord(char: Char) = char.isLetterOrDigit() || char == '-' || char == '_'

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
			return CssPiece.Value(listOf(text.kotlinAt(Span(start + 1, nameEnd))), quoted, Span(start, pos))
		}
		val close = scanner.closing(pos + 1)
		if (close < 0) {
			pos = end
			return null
		}
		pos = close + 1
		val items = scanner.listItems(Span(start + 2, close)).map(text::kotlinAt)
		return CssPiece.Value(items, quoted, Span(start, pos))
	}

	private companion object {
		/** What follows the `(` of a `url` that holds no string. */
		val UNQUOTED = Regex("\\s*[^\\s\"']")
	}
}
