package io.github.ayfri.lithe.compiler.editor

/** Minified [css] on indented lines, for reading. Strings and the `${...}` of constants are left as they are. */
fun formatCss(css: String): String = buildString {
	var depth = 0
	var index = 0
	fun newLine() {
		append('\n')
		repeat(depth) { append('\t') }
	}
	while (index < css.length) {
		val char = css[index]
		when {
			char == '\\' -> append(css, index, minOf(index + 2, css.length)).also { index++ }
			char == '"' || char == '\'' || css.startsWith("\${", index) -> {
				val closing = if (char == '$') '}' else char
				var end = index + 1
				while (end < css.length && css[end] != closing) end += if (css[end] == '\\') 2 else 1
				append(css, index, minOf(end + 1, css.length))
				index = end
			}
			char == '{' -> {
				depth++
				append(" {")
				newLine()
			}
			char == '}' -> {
				depth--
				/** The last declaration of a rule has no `;` in minified CSS, and a rule ends on its own line already. */
				if (isNotEmpty() && !endsWith('\n') && !endsWith('\t')) newLine()
				while (endsWith('\t')) setLength(length - 1)
				repeat(depth) { append('\t') }
				append('}')
				if (index < css.length - 1) newLine()
			}
			char == ';' -> {
				append(';')
				if (css.getOrNull(index + 1) != '}') newLine()
			}
			else -> append(char)
		}
		index++
	}
	append('\n')
}
