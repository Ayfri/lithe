package io.github.ayfri.lithe.compiler

/**
 * Tells which expressions are constant: literals and the names that hold one, joined by operators. They read no state and run no code of the app, so
 * their value never changes, so an attribute made of nothing else is written once and the browser has nothing to follow.
 *
 * The check is strict on purpose: a call, a member (`user.name`), a string template or a keyword could read state or run code, so none of them is
 * constant, whatever it does.
 */
internal object Constants {
	/** The groups that repeat are possessive: Java matches the others by recursion, which overflows the stack on a string of a few KB. */
	private val TOKEN = Regex(
		"(?<space>\\s+)|(?<literal>\"(?:[^\"\\\\$\\n]++|\\\\.)*+\"|'(?:[^'\\\\\\n]++|\\\\.)++'|0[xXbB]\\w+|\\d[\\d_]*(?:\\.\\d[\\d_]*)?(?:[eE][+-]?\\d+)?[fFLuU]*)|" +
			"(?<name>[A-Za-z_]\\w*)|(?<symbol>\\?:|==|!=|<=|>=|&&|\\|\\||[-+*/%<>!(),])",
	)
	private val LITERAL_NAMES = setOf("true", "false", "null")
	private val DECLARATION = Regex("^val\\s+([A-Za-z_]\\w*)\\s*(?::[^={]*)?=(?!=)")
	private val TRAILING_COMMENT = Regex("//[^\"'\\n]*$|/\\*(?:(?!\\*/)[^\"'])*\\*/")

	/**
	 * Whether [code] only combines literals and [known] names with operators. A predicate rather than a set, so markup leaves the shadowed names out
	 * without copying the names of the script for every expression.
	 */
	fun isConstant(code: String, known: (String) -> Boolean): Boolean {
		var position = 0
		/** Two operands in a row are an infix call, and a `(` after one calls it. */
		var operand = false
		while (position < code.length) {
			val token = TOKEN.matchAt(code, position) ?: return false
			position = token.range.last + 1
			if (token.groups["space"] != null) continue
			val name = token.groups["name"]?.value
			if (name != null || token.groups["literal"] != null) {
				if (operand || name != null && name !in LITERAL_NAMES && !known(name)) return false
				operand = true
			} else {
				if (operand && token.value == "(") return false
				operand = token.value == ")"
			}
		}
		return true
	}

	/** The name [statement] declares when it is a `val` that holds a constant expression, which may use [names]. */
	fun declaredBy(statement: Statement, names: Set<String>): String? {
		val match = DECLARATION.find(statement.declaration) ?: return null
		val value = statement.declaration.substring(match.range.last + 1).replace(TRAILING_COMMENT, "")
		return match.groupValues[1].takeIf { isConstant(value, names::contains) }
	}

	/** The names of the script `val`s that hold a constant expression, which may use the ones above them. */
	fun declared(script: List<Statement>): Set<String> {
		val names = HashSet<String>()
		for (statement in script) declaredBy(statement, names)?.let(names::add)
		return names
	}

	fun isConstant(attribute: Attribute, known: (String) -> Boolean): Boolean = when (attribute) {
		is StaticAttr, is RawAttr -> true
		is ExprAttr -> isConstant(attribute.expr.code, known)
		is InterpolatedAttr -> attribute.parts.all { it !is ValuePart.Expr || isConstant(it.expr.code, known) }
		is ListAttr -> attribute.items.all { isConstant(it.code, known) }
		is StyleAttr -> attribute.entries.all {
			isConstant(
				when (it) {
					is StyleEntry.Shorthand -> it.ident
					is StyleEntry.Expr -> it.expr.code
				},
				known,
			)
		}
		is SpreadAttr, is EventAttr, is BindAttr, is ThisAttr -> false
	}
}

