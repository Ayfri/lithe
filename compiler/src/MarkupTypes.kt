package io.github.ayfri.lithe.compiler

private const val MARKUP = "@Markup"
private const val COMPOSABLE = "@(?:androidx\\.compose\\.runtime\\.)?Composable\\b"

internal fun isMarkupType(type: String) = MARKUP in type

private val COMPOSABLE_TYPE = Regex(COMPOSABLE)

internal fun isComposableType(type: String) = COMPOSABLE_TYPE.containsMatchIn(type)

private val COMPOSABLE_DECLARATION = Regex("((?:(?:private|internal)\\s+)?(?:val|var)\\s+[A-Za-z_]\\w*)\\s*:\\s*\\(?\\s*$COMPOSABLE")

/** The `val name` of a script declaration with a `@Composable` type, which a tag composes, or null for any other statement. */
internal fun composableDeclaration(statement: Statement) = COMPOSABLE_DECLARATION.matchAt(statement.declaration, 0)?.groupValues?.get(1)

/** A script declaration with a `@Markup` type, which a tag renders: `val view: @Markup () -> Unit`. */
private val MARKUP_DECLARATION = Regex("(?:(?:private|internal)\\s+)?(?:val|var)\\s+[A-Za-z_]\\w*\\s*:\\s*\\(?\\s*@Markup\\b")

internal fun declaresMarkup(statement: Statement) = MARKUP_DECLARATION.matchesAt(statement.declaration, 0)

/** The code of [statement], where a `@Markup` type of its declaration is the one of accessors, like in a prop. */
internal fun scriptCode(statement: Statement): String {
	val code = statement.code.code
	if (!declaresMarkup(statement)) return code
	/** The comments and annotations in front of the declaration are kept as they are. */
	return code.removeSuffix(statement.declaration) + markupType(statement.declaration)
}

/**
 * The Kotlin type of a `@Markup` prop: the annotation is dropped and every parameter becomes an accessor, so the markup follows the values it receives.
 * `@Markup (User) -> Unit` is `(() -> User) -> Unit`.
 */
internal fun markupType(type: String): String {
	val at = type.indexOf(MARKUP)
	if (at < 0) return type
	val open = type.indexOf('(', at + MARKUP.length)
	val close = open + topLevel(type.substring(open)) { char, depth -> char == ')' && depth == 0 }
	val parameters = splitCommas(type.substring(open + 1, close)).filter { it.isNotBlank() }.joinToString { parameter ->
		val colon = topLevel(parameter) { char, depth -> char == ':' && depth == 0 }
		if (colon < 0) "() -> ${parameter.trim()}" else "${parameter.substring(0, colon).trim()}: () -> ${parameter.substring(colon + 1).trim()}"
	}
	return type.substring(0, at) + "(" + parameters + type.substring(close)
}

/** The parts of [list] between the commas outside brackets and type arguments. */
internal fun splitCommas(list: String): List<String> {
	val parts = ArrayList<String>()
	var rest = list
	while (true) {
		val comma = topLevel(rest) { char, depth -> char == ',' && depth == 0 }
		if (comma < 0) return parts + rest
		parts += rest.substring(0, comma)
		rest = rest.substring(comma + 1)
	}
}

/** The index of the first character matching [found], which gets the depth of brackets and type arguments after it, or -1. Arrows close nothing. */
private fun topLevel(code: String, found: (char: Char, depth: Int) -> Boolean): Int {
	var depth = 0
	for ((index, char) in code.withIndex()) {
		when (char) {
			'(', '[', '{', '<' -> depth++
			')', ']', '}' -> depth--
			'>' -> if (code.getOrNull(index - 1) != '-') depth--
		}
		if (found(char, depth)) return index
	}
	return -1
}

/** Whether [type] is one of functions: an arrow outside of every bracket, where `(() -> Unit)?` and `List<() -> Unit>` have theirs inside. */
internal fun isFunctionType(type: String): Boolean {
	var depth = 0
	for ((index, char) in type.withIndex()) when (char) {
		'(', '<' -> depth++
		')' -> depth--
		'>' -> if (type.getOrNull(index - 1) != '-') depth-- else if (depth == 0) return true
	}
	return false
}
