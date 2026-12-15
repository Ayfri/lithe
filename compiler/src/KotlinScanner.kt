package io.github.ayfri.lithe.compiler

/** Finds where Kotlin fragments end inside a `.lithe` text: it knows strings, templates, char literals and comments, so a `}` inside them doesn't count. */
class KotlinScanner(private val text: String, private val diagnostics: Diagnostics) {
	/** Index of the bracket closing the `(`, `[` or `{` at [open], or -1 after reporting an error. */
	fun closing(open: Int): Int = walk(open, text.length) { _, depth -> depth == 0 }.coerceAtLeast(-1)

	/** Splits [span] at [separator] characters that are outside brackets, strings and comments. The parts are trimmed, `a, b` gives `a` and `b`. */
	fun splitTopLevel(span: Span, separator: Char): List<Span> {
		val parts = ArrayList<Span>()
		var start = span.start
		walk(span.start, span.end) { index, depth ->
			if (depth == 0 && text[index] == separator) {
				parts += trim(Span(start, index))
				start = index + 1
			}
			false
		}
		return parts + trim(Span(start, span.end))
	}

	/** The end of the line [from] is on, or of a later one while brackets or a string are open. */
	fun lineEnd(from: Int): Int = walk(from, text.length) { index, depth -> depth == 0 && text[index] == '\n' }.let { if (it < 0) text.length else it }

	/** The index of the first `->` from [from] that is outside brackets and strings, or -1. */
	fun arrow(from: Int): Int = walk(from, text.length) { index, depth -> depth == 0 && text.startsWith("->", index) }.coerceAtLeast(-1)

	/** The indexes of the `{` of the code of [span], the ones of strings and comments left out. */
	fun braces(span: Span): List<Int> {
		val braces = ArrayList<Int>()
		walk(span.start, span.end) { index, _ ->
			if (text[index] == '{') braces += index
			false
		}
		return braces
	}

	/**
	 * The entries of a list of expressions: [span] split at the commas outside brackets, strings and type arguments, where a `<` right after a name opens
	 * the latter. A `<` that doesn't close inside its brackets is a comparison, and one that never closes makes every comma split.
	 */
	fun listItems(span: Span): List<Span> {
		val parts = ArrayList<Span>()
		var start = span.start
		/** The bracket depth of each open `<`. */
		val types = ArrayList<Int>()
		walk(span.start, span.end) { index, depth ->
			val char = text[index]
			while (types.isNotEmpty() && types.last() > depth) types.removeLast()
			when {
				char == '<' && index > span.start && isIdentifierPart(text[index - 1]) && text.getOrNull(index + 1)?.let { it != '=' && !it.isWhitespace() } == true -> types.add(depth)
				char == '>' && types.isNotEmpty() && text[index - 1] != '-' -> types.removeLast()
				char == ',' && depth == 0 && types.isEmpty() -> {
					parts += trim(Span(start, index))
					start = index + 1
				}
			}
			false
		}
		val items = if (types.isEmpty()) parts + trim(Span(start, span.end)) else splitTopLevel(span, ',')
		return items.filter { it.start < it.end }
	}

	/** The head of a lambda at the start of [span], parameters and `->` included, or null: `user ->`, `a, b ->`, `(a, b) ->`, `_ ->`. */
	fun lambdaParams(span: Span): Span? {
		val match = LAMBDA_HEAD.matchAt(text, span.start) ?: return null
		return if (match.range.last < span.end) Span(span.start, match.range.last + 1) else null
	}

	/**
	 * The identifiers of the code of [span] that don't name a member: `a` and `b` in `a.c + "$b"`. Strings and comments are left out, `$name` templates
	 * are included.
	 */
	fun references(span: Span): List<Span> = identifiers(span, members = false)

	/** The identifiers of the code of [span], the names of members included with [members]. Strings and comments are left out, `$name` templates are included. */
	fun identifiers(span: Span, members: Boolean = true): List<Span> {
		val found = ArrayList<Span>()
		val add = { index: Int -> found += Span(index, identifierEnd(index)) }
		walk(span.start, span.end, onTemplate = add) { index, _ ->
			if (isIdentifierStart(text[index]) && (index == span.start || !isIdentifierPart(text[index - 1]))) {
				val member = text.getOrNull(index - 1) == '.' && text.getOrNull(index - 2) != '.'
				if (members || !member) add(index)
			}
			false
		}
		return found
	}

	/** The lines of [span] that start inside a string, the emitter must not re-indent them. */
	fun stringLineRanges(span: Span): List<Span> {
		val lines = ArrayList<Span>()
		val onStringLine = { lineStart: Int -> lines += Span(lineStart, text.indexOf('\n', lineStart).let { if (it < 0 || it > span.end) span.end else it }) }
		walk(span.start, span.end, onStringLine = onStringLine) { _, _ -> false }
		return lines
	}

	/** [span] without the comment that ends it: `String` in `String // shown in the header`. */
	fun withoutTrailingComment(span: Span): Span {
		var comment = -1
		walk(span.start, span.end, onComment = { if (comment < 0) comment = it }) { index, _ ->
			if (!text[index].isWhitespace()) comment = -1
			false
		}
		return if (comment < 0) span else trim(Span(span.start, comment))
	}

	fun trim(span: Span): Span {
		var (start, end) = span
		while (start < end && text[start].isWhitespace()) start++
		while (end > start && text[end - 1].isWhitespace()) end--
		return Span(start, end)
	}

	fun identifierEnd(from: Int): Int {
		var end = from
		while (end < text.length && isIdentifierPart(text[end])) end++
		return end
	}

	/**
	 * Walks the code of `[from, to)` and calls [onCode] with the index of each code character and the number of brackets, string and template
	 * contexts open after it. Stops when [onCode] returns true and gives its index, otherwise returns [EXHAUSTED], or [FAILED] after a mismatched bracket.
	 * [onStringLine] gets the start of each line that begins inside a string, [onTemplate] the start of each `$name` of a string, [onComment] the start of
	 * each comment.
	 */
	private fun walk(
		from: Int,
		to: Int,
		onStringLine: (Int) -> Unit = {},
		onTemplate: (Int) -> Unit = {},
		onComment: (Int) -> Unit = {},
		onCode: (index: Int, depth: Int) -> Boolean,
	): Int {
		/** Each entry is the expected closer of a bracket, `"` for a string or `R` for a raw string, `openers` holds the matching start indexes. */
		val stack = ArrayList<Char>()
		val openers = ArrayList<Int>()
		fun push(char: Char, index: Int) {
			stack += char
			openers += index
		}
		fun pop() {
			stack.removeLast()
			openers.removeLast()
		}

		var i = from
		while (i < to) {
			val char = text[i]
			when (stack.lastOrNull()) {
				'"', 'R' -> {
					val raw = stack.last() == 'R'
					when {
						char == '\n' -> onStringLine(i + 1)
						char == '\\' && !raw -> i++
						text.startsWith("\${", i) -> {
							push('}', i)
							i++
						}
						char == '$' && i + 1 < to && isIdentifierStart(text[i + 1]) -> onTemplate(i + 1)
						char == '"' && !raw -> pop()
						char == '"' -> {
							var run = 0
							while (i + run < to && text[i + run] == '"') run++
							if (run >= 3) pop()
							i += run - 1
						}
					}
				}
				else -> {
					var code = false
					when {
						text.startsWith("\"\"\"", i) -> {
							push('R', i)
							i += 2
						}
						char == '"' -> push('"', i)
						char == '\'' -> i = text.indexOf('\'', i + if (text.getOrNull(i + 1) == '\\') 3 else 2).let { if (it < 0) i else it }
						text.startsWith("//", i) -> {
							onComment(i)
							i = endOf("\n", i) - 1
						}
						text.startsWith("/*", i) -> {
							onComment(i)
							i = blockCommentEnd(i)
						}
						char == '`' -> i = endOf("`", i + 1)
						char in OPENERS -> {
							push(OPENERS.getValue(char), i)
							code = true
						}
						char in CLOSERS -> {
							if (stack.lastOrNull() != char) {
								val expected = stack.lastOrNull()?.let { "expected `$it` but found `$char`" } ?: "unexpected `$char`"
								diagnostics.error(Span(i, i + 1), expected)
								return FAILED
							}
							pop()
							code = true
						}
						else -> code = true
					}
					if (code && onCode(i, stack.size)) return i
				}
			}
			i++
		}
		if (stack.isNotEmpty()) diagnostics.error(Span(openers[0], openers[0] + 1), "`${text[openers[0]]}` is never closed")
		return EXHAUSTED
	}

	private fun endOf(string: String, from: Int) = text.indexOf(string, from).let { if (it < 0) text.length else it }

	/** Kotlin block comments nest. Returns the index of the final `/`. */
	private fun blockCommentEnd(from: Int): Int {
		var depth = 0
		var i = from
		while (i < text.length) {
			when {
				text.startsWith("/*", i) -> {
					depth++
					i += 2
				}
				text.startsWith("*/", i) -> {
					i += 2
					if (--depth == 0) return i - 1
				}
				else -> i++
			}
		}
		return text.length
	}

	companion object {
		private const val EXHAUSTED = -1
		private const val FAILED = -2
		private val OPENERS = mapOf('(' to ')', '[' to ']', '{' to '}')
		private val CLOSERS = OPENERS.values.toSet()
		private const val IDENTIFIER = "[A-Za-z_][A-Za-z0-9_]*"
		private val LAMBDA_HEAD = Regex("\\s*(?:$IDENTIFIER(?:\\s*,\\s*$IDENTIFIER)*|\\(\\s*$IDENTIFIER(?:\\s*,\\s*$IDENTIFIER)*\\s*\\))\\s*->")

		fun isIdentifierStart(char: Char) = char.isLetter() || char == '_'
		fun isIdentifierPart(char: Char) = char.isLetterOrDigit() || char == '_'
	}
}
