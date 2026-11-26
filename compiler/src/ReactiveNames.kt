package io.github.ayfri.lithe.compiler

/**
 * The names of a component whose reads can change: props, delegated declarations of the script, and the script functions that read one. A script runs
 * once, so a plain `val` that reads one of them keeps its first value, which is reported as a warning.
 */
internal class ReactiveNames(
	private val text: String,
	private val scanner: KotlinScanner,
	props: List<Prop>,
	private val statements: List<Statement>,
) {
	/** Names declared with `by`, whose type Kotlin can't smart cast. */
	val delegated: Set<String> = props.mapTo(HashSet()) { it.name }.also { names ->
		for (statement in statements) if (DELEGATED.containsMatchIn(statement.code.code)) names += statement.declares
	}

	fun warnings(diagnostics: Diagnostics) {
		val reactive = HashSet(delegated)
		/** A function that reads a reactive name is one too. */
		do {
			val found = statements.filter { it.isFunction() && it.declares.none(reactive::contains) && reads(it.code.span, reactive) != null }
			for (statement in found) reactive += statement.declares
		} while (found.isNotEmpty())

		for (statement in statements) {
			if (DELEGATED.containsMatchIn(statement.code.code)) continue
			val declaration = PLAIN_VAL.find(statement.code.code) ?: continue
			val start = statement.code.span.start + declaration.range.last + 1
			val value = scanner.trim(Span(start, statement.code.span.end))
			/** A lambda reads when it is called, which is when the value is current. */
			if (value.start >= value.end || text[value.start] == '{') continue
			val read = reads(value, reactive) ?: continue
			val name = declaration.groupValues[1]
			diagnostics.warning(statement.code.span, "`$name` is computed once and doesn't follow `$read`, write `val $name by derived { ... }`")
		}
	}

	private fun reads(span: Span, names: Set<String>) = scanner.references(span).map { text.substring(it.start, it.end) }.firstOrNull { it in names }

	private fun Statement.isFunction() = FUNCTION.containsMatchIn(code.code)

	private companion object {
		val DELEGATED = Regex("^[^{=]*\\b(?:val|var)\\s+[^={]*?\\sby\\b")
		val PLAIN_VAL = Regex("^\\s*(?:(?:private|internal)\\s+)?val\\s+([A-Za-z_]\\w*)\\s*(?::[^=]*)?=")
		val FUNCTION = Regex("^\\s*(?:(?:private|internal|inline|suspend|operator|infix)\\s+)*fun\\b")
	}
}
