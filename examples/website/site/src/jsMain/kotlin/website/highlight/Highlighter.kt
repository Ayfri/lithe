package website.highlight

/**
 * Highlights code as HTML: escaped text, with the tokens in `<span class="t-…">`, which `site.css` colors. It knows the languages of the documentation:
 * `.lithe` files (HTML with Kotlin in `<script kotlin>`, braces, `@` blocks and Kotlin values in `<style>`), Kotlin, CSS, shell, YAML, JSON and TOML.
 * Anything else is only escaped. It reads tokens, not a grammar, so a construct it misreads keeps its text and only loses its colors.
 *
 * The classes: `k` keyword, `s` string, `e` escape, `c` comment, `n` number, `t` tag or selector, `a` attribute or key, `f` declared function or command,
 * `l` call, `y` type or component, `b` Lithe block, `p` braces of an expression, `o` operator or punctuation, `v` CSS property, `m` annotation, `r` variable,
 * `i` the `it` of a lambda, `g` named argument, `x` constant, and `u` an indent guide, see [indentGuides].
 */
fun highlight(code: String, language: String, guides: Boolean = true): String =
	Highlighter(code.replace("\r\n", "\n")).render(language).let { if (guides) indentGuides(it) else it }

/**
 * Wraps each nested indent unit of [html] in `t-u`, which draws a guide like IntelliJ IDEA: the first level stays bare. A file indented by two spaces has a
 * guide every two, any other every tab or four spaces. The playground leaves them out, since its text has to line up with the editor under it.
 */
private fun indentGuides(html: String): String {
	val unit = if (TWO_SPACE_LINE.containsMatchIn(html)) "  " else "    "
	val leading = Regex("(^|\\n)(\\t|$unit)([\\t ]*)")
	val units = Regex("\\t|$unit")
	return html.replace(leading) { match ->
		val (start, first, nested) = match.destructured
		start + first + nested.replace(units) { "<span class=\"t-u\">${it.value}</span>" }
	}
}

private val TWO_SPACE_LINE = Regex("^ {2}\\S", RegexOption.MULTILINE)

private class Highlighter(val code: String) {
	private val out = StringBuilder()
	private var at = 0

	fun render(language: String): String {
		when (language.lowercase()) {
			"kotlin", "kt", "kts" -> kotlin(code.length)
			"html", "lithe", "xml", "svelte" -> markup()
			"css", "scss" -> css(code.length)
			"shell", "sh", "bash", "powershell", "ps1", "console" -> lines(::shellLine)
			"yaml", "yml" -> lines(::yamlLine)
			"toml" -> lines(::tomlLine)
			"json" -> json()
			else -> span(null, code)
		}
		return out.toString()
	}

	private fun span(kind: Char?, text: String) {
		if (text.isEmpty()) return
		if (kind != null) out.append("<span class=\"t-").append(kind).append("\">")
		for (char in text) when (char) {
			'&' -> out.append("&amp;")
			'<' -> out.append("&lt;")
			'>' -> out.append("&gt;")
			else -> out.append(char)
		}
		if (kind != null) out.append("</span>")
	}

	/** Writes the code from [at] to [end] as [kind] and moves there. */
	private fun take(kind: Char?, end: Int) {
		span(kind, code.substring(at, end))
		at = end
	}

	private fun match(regex: Regex) = regex.matchAt(code, at)?.value

	private fun endOf(found: Int, fallback: Int) = if (found < 0) fallback else found

	/** The offset after the bracket that closes the [open] one at [start], strings skipped, or the end of the code. */
	private fun closing(start: Int, open: Char = '{', close: Char = '}'): Int {
		var depth = 0
		var index = start
		while (index < code.length) {
			when (code[index]) {
				'"' -> index = stringEnd(index) - 1
				open -> depth++
				close -> if (--depth == 0) return index + 1
			}
			index++
		}
		return code.length
	}

	/** The offset after the Kotlin string that starts at [start], raw or not. */
	private fun stringEnd(start: Int): Int {
		if (code.startsWith("\"\"\"", start)) return endOf(code.indexOf("\"\"\"", start + 3), code.length - 3) + 3
		var index = start + 1
		while (index < code.length && code[index] != '"' && code[index] != '\n') index += if (code[index] == '\\') 2 else 1
		return (index + 1).coerceAtMost(code.length)
	}

	/** `{expr}` of the markup, or `${expr}` of a string or a style when [prefix] is 1: the braces in `p`, the expression as Kotlin. */
	private fun embedded(prefix: Int) {
		val end = closing(at + prefix)
		take('p', at + prefix + 1)
		kotlin(end - 1)
		take('p', end)
	}

	/** Kotlin up to [end]: a name before `(` or `{` is a call, unless `fun` declares it, and a name before `=` in parentheses names an argument. */
	private fun kotlin(end: Int) {
		var previous = ""
		var depth = 0
		while (at < end) {
			val char = code[at]
			when {
				code.startsWith("//", at) -> take('c', endOf(code.indexOf('\n', at), end).coerceAtMost(end))
				code.startsWith("/*", at) -> take('c', (endOf(code.indexOf("*/", at), end - 2) + 2).coerceAtMost(end))
				char == '"' -> kotlinString(stringEnd(at).coerceAtMost(end))
				char == '\'' -> take('s', at + (match(CHAR)?.length ?: 1))
				char.isDigit() -> take('n', at + match(NUMBER)!!.length)
				char == '@' && code.getOrNull(at + 1)?.isLetter() == true -> take('m', at + match(WORD_AT)!!.length)
				char.isLetter() || char == '_' || char == '`' -> {
					val word = match(IDENTIFIER)!!
					val next = (at + word.length..<end).firstOrNull { code[it] != ' ' && code[it] != '\t' } ?: end
					val called = code.getOrNull(next) == '(' || code.getOrNull(next) == '{' || match(TYPE_ARGUMENTS_CALL, at + word.length)
					take(
						when {
							word in KEYWORDS -> 'k'
							word == "it" -> 'i'
							CONSTANT.matches(word) -> 'x'
							word.first().isUpperCase() -> 'y'
							previous == "fun" -> 'f'
							called -> 'l'
							depth > 0 && code.getOrNull(next) == '=' && code.getOrNull(next + 1) != '=' -> 'g'
							else -> null
						},
						at + word.length,
					)
					previous = word
				}
				char in OPERATORS -> {
					val stop = (at..<end).firstOrNull { code[it] !in OPERATORS || it > at && (code.startsWith("//", it) || code.startsWith("/*", it)) } ?: end
					depth += (at..<stop).count { code[it] == '(' } - (at..<stop).count { code[it] == ')' }
					take('o', stop)
				}
				else -> take(null, at + 1)
			}
		}
	}

	private fun match(regex: Regex, from: Int) = regex.matchAt(code, from) != null

	/** A string that ends at [end], its `${expr}` templates as Kotlin and its escapes apart. */
	private fun kotlinString(end: Int) {
		var index = at
		while (index < end) {
			when {
				code[index] == '\\' -> {
					take('s', index)
					take('e', (index + if (code.getOrNull(index + 1) == 'u') 6 else 2).coerceAtMost(end))
					index = at
				}
				code.startsWith("\${", index) -> {
					take('s', index)
					embedded(1)
					index = at
				}
				else -> index++
			}
		}
		if (end > at) take('s', end)
	}

	private fun markup() {
		var blockBrace = false
		while (at < code.length) {
			val char = code[at]
			val next = code.getOrNull(at + 1)
			when {
				code.startsWith("<!--", at) -> take('c', endOf(code.indexOf("-->", at), code.length - 3) + 3)
				code.startsWith("</", at) -> {
					val close = endOf(code.indexOf('>', at), code.length - 1)
					take('o', at + 2)
					take(if (code.getOrNull(at)?.isUpperCase() == true) 'y' else 't', close)
					take('o', close + 1)
				}
				char == '<' && (next?.isLetter() == true || next == '{') -> tag()
				char == '@' && next?.isLetter() == true && code.getOrNull(at - 1)?.isLetterOrDigit() != true -> blockBrace = block()
				char == '{' -> {
					val first = code.substring(at + 1).trimStart(' ', '\t').firstOrNull()
					if (blockBrace || first == null || first == '\n' || first == '<') take('p', at + 1) else embedded(0)
					blockBrace = false
				}
				char == '}' -> take('p', at + 1)
				else -> take(null, endOf(code.indexOfAny(charArrayOf('<', '@', '{', '}'), at + 1), code.length))
			}
		}
	}

	/** An `@` block or directive of the markup, true when a `{` that opens markup follows it. */
	private fun block(): Boolean {
		val word = match(WORD_AT)!!
		take('b', at + word.length)
		when (word) {
			"@val" -> {
				kotlin(endOf(code.indexOf('\n', at), code.length))
				return false
			}
			"@fun" -> match(SPACED_IDENTIFIER)?.let { take('f', at + it.length) }
			"@else" -> match(ELSE_IF)?.let { take('k', at + it.length) }
		}
		val gap = match(SPACES)!!.length
		if (code.getOrNull(at + gap) == '(') {
			take(null, at + gap)
			val end = closing(at, '(', ')')
			take(null, at + 1)
			kotlin(end - 1)
			take(null, end)
		}
		return code.substring(at).trimStart(' ', '\t').startsWith("{")
	}

	private fun tag() {
		take('o', at + 1)
		if (code[at] == '{') {
			embedded(0)
			attributes()
			return
		}
		val name = match(TAG)!!
		take(if (name.first().isUpperCase()) 'y' else 't', at + name.length)
		val (attributes, closed) = attributes()
		if (closed) return
		val end = { close: String -> endOf(code.indexOf(close, at), code.length) }
		when (name.lowercase()) {
			"script" -> if ("kotlin" in attributes) kotlin(end("</script")) else take(null, end("</script"))
			"style" -> css(end("</style"))
		}
	}

	/** The attributes of a tag up to its `>`: the names it holds, and whether it ends with `/>`. */
	private fun attributes(): Pair<List<String>, Boolean> {
		val names = ArrayList<String>()
		while (at < code.length && code[at] != '>') {
			val char = code[at]
			when {
				code.startsWith("/>", at) -> {
					take('o', at + 2)
					return names to true
				}
				char == '{' -> embedded(0)
				char == '"' || char == '\'' -> quoted(char)
				char == '=' || char == '/' -> take('o', at + 1)
				char.isWhitespace() -> take(null, at + 1)
				else -> {
					val name = match(ATTRIBUTE) ?: char.toString()
					names += name
					take(if (name.startsWith('@')) 'b' else 'a', at + name.length)
				}
			}
		}
		if (at < code.length) take('o', at + 1)
		return names to false
	}

	/** A quoted attribute value, its `{expr}` parts as Kotlin. */
	private fun quoted(quote: Char) {
		val end = endOf(code.indexOf(quote, at + 1), code.length - 1) + 1
		take('s', at + 1)
		while (at < end - 1) {
			val brace = code.indexOf('{', at).takeIf { it in at..<end - 1 } ?: break
			take('s', brace)
			embedded(0)
		}
		take('s', end.coerceAtLeast(at))
	}

	private fun css(end: Int) {
		while (at < end) {
			val char = code[at]
			when {
				char.isWhitespace() || char == '{' || char == '}' || char == ';' -> take(null, at + 1)
				code.startsWith("/*", at) -> take('c', (endOf(code.indexOf("*/", at), end - 2) + 2).coerceAtMost(end))
				else -> {
					val stop = statementEnd(end)
					if (code.getOrNull(stop) == '{') prelude(stop) else declaration(stop)
				}
			}
		}
	}

	/** Where the CSS statement at [at] ends: its `{`, `;` or `}`, outside strings and `${}`. */
	private fun statementEnd(end: Int): Int {
		var index = at
		while (index < end) {
			when {
				code[index] == '"' || code[index] == '\'' -> index = endOf(code.indexOf(code[index], index + 1), end)
				code.startsWith("\${", index) -> index = closing(index + 1) - 1
				code[index] == '{' || code[index] == ';' || code[index] == '}' -> return index
			}
			index++
		}
		return end
	}

	/** A selector, or the prelude of an at-rule, up to its `{`: selectors in `t`, what parentheses hold as values. */
	private fun prelude(stop: Int) {
		val rule = code[at] == '@'
		if (rule) take('k', at + match(WORD_AT)!!.length)
		var depth = 0
		while (at < stop) {
			val char = code[at]
			when {
				code.startsWith("\${", at) -> embedded(1)
				char == '$' && match(TEMPLATE_NAME) != null -> take('r', at + match(TEMPLATE_NAME)!!.length)
				char == '(' || char == ')' -> {
					depth += if (char == '(') 1 else -1
					take(null, at + 1)
				}
				(rule || depth > 0) && char.isDigit() -> take('n', at + match(CSS_NUMBER)!!.length)
				else -> take(if (rule || depth > 0) null else 't', endOf(code.indexOfAny(charArrayOf('$', '(', ')'), at + 1), stop).coerceAtMost(stop))
			}
		}
	}

	/** `property: value`, up to [stop]. */
	private fun declaration(stop: Int) {
		val colon = code.indexOf(':', at).takeIf { it in at..<stop }
		if (colon != null) {
			take('v', colon)
			take(null, colon + 1)
		}
		while (at < stop) {
			val char = code[at]
			when {
				code.startsWith("\${", at) -> embedded(1)
				char == '$' && match(TEMPLATE_NAME) != null -> take('r', at + match(TEMPLATE_NAME)!!.length)
				char == '"' || char == '\'' -> take('s', (endOf(code.indexOf(char, at + 1), stop - 1) + 1).coerceAtMost(stop))
				char == '#' && match(HEX) != null -> take('n', at + match(HEX)!!.length)
				char.isDigit() || (char == '.' || char == '-') && code.getOrNull(at + 1)?.isDigit() == true -> take('n', at + match(CSS_NUMBER)!!.length)
				char == '!' -> take('k', at + (match(IMPORTANT)?.length ?: 1))
				char.isLetter() || char == '-' && match(CSS_WORD) != null -> {
					val word = match(CSS_WORD)!!
					take(if (code.getOrNull(at + word.length) == '(') 'f' else null, at + word.length)
				}
				else -> take(null, at + 1)
			}
		}
	}

	private fun lines(line: (String) -> Unit) {
		code.split('\n').forEachIndexed { index, text ->
			if (index > 0) out.append('\n')
			line(text)
		}
	}

	private fun shellLine(line: String) {
		val comment = line.indexOf('#').takeIf { it == 0 || it > 0 && line[it - 1] == ' ' }
		val command = if (comment == null) line else line.substring(0, comment)
		val first = command.indexOfFirst { !it.isWhitespace() }
		val last = SHELL_TOKEN.findAll(command).fold(0) { from, token ->
			span(null, command.substring(from, token.range.first))
			val text = token.value
			span(
				when {
					token.range.first == first -> 'f'
					text.startsWith('"') || text.startsWith('\'') -> 's'
					text.startsWith('-') -> 'a'
					text.startsWith('$') -> 'r'
					else -> null
				},
				text,
			)
			token.range.last + 1
		}
		span(null, command.substring(last))
		if (comment != null) span('c', line.substring(comment))
	}

	private fun yamlLine(line: String) {
		val comment = line.indexOf(" #").takeIf { it >= 0 } ?: line.indexOf('#').takeIf { it == 0 }
		val content = if (comment == null) line else line.substring(0, comment)
		val key = YAML_KEY.matchAt(content, 0)
		if (key != null) {
			span(null, key.groupValues[1])
			span('a', key.groupValues[2])
			span(null, ":")
		}
		val rest = content.substring(key?.value?.length ?: 0)
		val value = rest.trim()
		span(if (value.startsWith('"') || value.startsWith('\'')) 's' else if (value in setOf("true", "false", "null")) 'k' else null, rest)
		if (comment != null) span('c', line.substring(comment))
	}

	private fun tomlLine(line: String) {
		val trimmed = line.trimStart()
		when {
			trimmed.startsWith('#') -> span('c', line)
			trimmed.startsWith('[') -> span('t', line)
			'=' in line -> {
				val (key, value) = line.split('=', limit = 2)
				span('a', key)
				span(null, "=")
				span(if (value.trim().startsWith('"')) 's' else null, value)
			}
			else -> span(null, line)
		}
	}

	private fun json() {
		while (at < code.length) {
			val char = code[at]
			when {
				char == '"' -> {
					val end = stringEnd(at)
					take(if (code.substring(end).trimStart().startsWith(':')) 'a' else 's', end)
				}
				char.isDigit() || char == '-' -> take('n', at + (match(NUMBER)?.length ?: 1))
				char.isLetter() -> take('k', at + match(IDENTIFIER)!!.length)
				else -> take(null, at + 1)
			}
		}
	}

	private companion object {
		val IDENTIFIER = Regex("""`[^`\n]*`|[A-Za-z_][A-Za-z0-9_]*""")
		/** Type arguments between a name and its parentheses, `listOf<String>(`. */
		val TYPE_ARGUMENTS_CALL = Regex("""\s*<[\w\s,.?*:<>]*>\s*[({]""")
		val CONSTANT = Regex("""[A-Z][A-Z0-9_]+""")
		const val OPERATORS = "(){}[].,:;=+-*/%<>!?&|^~"
		val SPACED_IDENTIFIER = Regex("""\s*[A-Za-z_][A-Za-z0-9_]*""")
		val WORD_AT = Regex("""@[A-Za-z_][A-Za-z0-9_-]*""")
		val NUMBER = Regex("""-?(0[xX][0-9a-fA-F_]+|\d[\d_]*(\.\d[\d_]*)?([eE][+-]?\d+)?)[fFLuU]*""")
		val CHAR = Regex("""'(\\.[^']*|[^'\\])'""")
		val TAG = Regex("""[A-Za-z][A-Za-z0-9.:-]*""")
		val ATTRIBUTE = Regex("""[@*]?[A-Za-z_:][A-Za-z0-9_:.\-]*""")
		val ELSE_IF = Regex("""\s+if\b""")
		val SPACES = Regex("""[ \t]*""")
		val TEMPLATE_NAME = Regex("""\$[A-Za-z_][A-Za-z0-9_]*""")
		val HEX = Regex("""#[0-9a-fA-F]{3,8}\b""")
		val CSS_NUMBER = Regex("""-?\d*\.?\d+(%|[a-zA-Z]+)?""")
		val CSS_WORD = Regex("""-*[A-Za-z_][A-Za-z0-9_-]*""")
		val IMPORTANT = Regex("""!\s*important""")
		val SHELL_TOKEN = Regex(""""[^"]*"|'[^']*'|\$\{?[A-Za-z_][A-Za-z0-9_]*\}?|--?[A-Za-z][\w-]*|[^\s"']+""")
		val YAML_KEY = Regex("""(\s*-?\s*)([A-Za-z_][\w.-]*):(?=\s|$)""")
		val KEYWORDS = setOf(
			"package", "import", "class", "interface", "object", "fun", "val", "var", "if", "else", "when", "for", "while", "do", "return", "break", "continue",
			"in", "is", "as", "typealias", "by", "get", "set", "this", "super", "null", "true", "false", "try", "catch", "finally", "throw", "where", "init",
			"constructor", "companion", "data", "sealed", "enum", "annotation", "inline", "value", "open", "override", "private", "public", "protected",
			"internal", "abstract", "final", "lateinit", "const", "suspend", "operator", "infix", "tailrec", "external", "reified", "crossinline",
			"noinline", "vararg", "out", "context", "expect", "actual", "prop",
		)
	}
}
