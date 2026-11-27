package io.github.ayfri.lithe.compiler

/**
 * Warns about what a component declares and never needs: a prop or a script declaration whose name appears nowhere else in the file, and a `state` nothing
 * writes. Both look at the whole text, comments and strings included, so they stay silent whenever the name could be used.
 */
internal fun lint(source: LitheSource, file: LitheFile, script: List<Statement>, diagnostics: Diagnostics) {
	if (file.props.isEmpty() && script.isEmpty()) return
	val words = Words(source.content)
	fun unused(name: String) = words.counts[name] == 1

	for (prop in file.props) {
		if (unused(prop.name)) diagnostics.warning(prop.span, "the prop `${prop.name}` is never used")
	}
	for (statement in script) {
		/** One name only: a destructuring can need some of its names, and an `operator fun` is called without its name. */
		val name = statement.declares.singleOrNull() ?: continue
		if (!OWN_NAME.containsMatchIn(statement.declaration)) continue
		if (unused(name)) diagnostics.warning(statement.code.span, "`$name` is never used")
		else if (name !in words.written && STATE.containsMatchIn(statement.declaration)) {
			diagnostics.warning(statement.code.span, "`$name` is never assigned or bound, so it never changes and a `val` without `state` is enough")
		}
	}
}

private val OWN_NAME = Regex("^(?:val|var|fun)\\b")
private val STATE = Regex("^var\\s+\\w+\\s*(?::[^=]*?)?\\s+by\\s+state\\b")

/**
 * How often each word of [text] appears, and which ones are written: assigned, `+=` and `++` included, referenced as `::name`, which binds it, or filled
 * by a `@ref`. One walk by hand for every name at once: regexes take a third of the compilation, and one search per name seconds on a large component.
 */
private class Words(private val text: String) {
	val counts = HashMap<String, Int>()
	val written = HashSet<String>()

	init {
		var start = 0
		while (start < text.length) {
			if (!KotlinScanner.isIdentifierPart(text[start])) {
				start++
				continue
			}
			var end = start + 1
			while (end < text.length && KotlinScanner.isIdentifierPart(text[end])) end++
			val word = text.substring(start, end)
			counts.merge(word, 1, Int::plus)
			if (isWritten(start, end)) written += word
			start = end
		}
	}

	private fun isWritten(start: Int, end: Int): Boolean {
		var before = start - 1
		while (before >= 0 && text[before].isWhitespace()) before--
		fun follows(token: String) = text.regionMatches(before + 1 - token.length, token, 0, token.length)
		if (follows("++") || follows("--") || follows("::") || follows("@ref={")) return true
		/** A member of another value. */
		if (text.getOrNull(start - 1) == '.') return false
		var after = end
		while (after < text.length && text[after].isWhitespace()) after++
		val next = text.getOrNull(after + 1)
		return when (text.getOrNull(after)) {
			'=' -> next != '='
			'+' -> next == '=' || next == '+'
			'-' -> next == '=' || next == '-'
			'*', '/', '%' -> next == '='
			else -> false
		}
	}
}
