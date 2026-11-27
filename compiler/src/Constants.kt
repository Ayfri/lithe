package io.github.ayfri.lithe.compiler

/**
 * Tells which expressions are constant: literals and the names that hold one, joined by operators. They read no state and run no code of the app, so
 * their value never changes. The browser then has nothing to follow, and a component made of nothing else needs no browser at all, see [inertUses].
 *
 * The check is strict on purpose: a call, a member (`user.name`), a string template or a keyword could read state or run code, so none of them is
 * constant, whatever it does.
 */
internal object Constants {
	private val TOKEN = Regex(
		"(?<space>\\s+)|(?<literal>\"(?:[^\"\\\\$\\n]|\\\\.)*\"|'(?:[^'\\\\\\n]|\\\\.)+'|0[xXbB]\\w+|\\d[\\d_]*(?:\\.\\d[\\d_]*)?(?:[eE][+-]?\\d+)?[fFLuU]*)|" +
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

/**
 * The components an inert component renders, or null when it needs the browser. An inert one holds no state, listens to nothing and evaluates constants
 * only, so the page rendered at build time is all there ever is. Its props count as constants, which holds only when what renders it is inert too: a page
 * needs no client when every component it renders is inert.
 */
internal fun inertUses(file: LitheFile, script: List<Statement>, stylesheet: Stylesheet?): Set<String>? {
	if (stylesheet?.variables?.isNotEmpty() == true) return null
	val names = HashSet<String>()
	for (prop in file.props) {
		if (prop.mutable || prop.default != null && !Constants.isConstant(prop.default.code, names::contains)) return null
		names += prop.name
	}
	for (statement in script) {
		/** A statement without a declaration is a comment. */
		if (statement.declaration.isBlank()) continue
		names += Constants.declaredBy(statement, names) ?: return null
	}

	val uses = HashSet<String>()
	/** What a parent gives the rest prop is constant when the parent is inert, so spreading it keeps a component inert. */
	val rest = file.props.firstOrNull { it.rest }?.name
	fun inert(nodes: List<Node>, names: Set<String>): Boolean {
		var scope = names
		fun constant(code: Kotlin) = Constants.isConstant(code.code, scope::contains)
		fun constant(attributes: List<Attribute>) = attributes.all { attribute ->
			attribute is SpreadAttr && attribute.expr.code.trim() == rest && rest in scope || Constants.isConstant(attribute) { it in scope }
		}
		return nodes.all { node ->
			when (node) {
				is TextNode, is CommentNode -> true
				is ExprNode -> constant(node.expr)
				is HtmlNode -> constant(node.expr)
				is ElementNode -> (node.dynamic?.let(::constant) ?: true) && constant(node.attributes) && inert(node.children, scope)
				is ComponentNode -> {
					uses += node.name
					constant(node.attributes) && node.rest?.let { constant(it.attributes) } != false && inert(node.children, scope) &&
						node.fills.all { it.params == null && inert(it.children, scope) }
				}
				is IfNode -> node.branches.all { branch -> (branch.condition?.let(::constant) ?: true) && inert(branch.children, scope) }
				is ValNode -> constant(node.value).also { scope = scope + node.name }
				is HeadNode -> inert(node.children, scope)
				/** Only a children prop renders here, since an inert component declares no `@fun`. */
				is RenderNode -> node.args?.let(::constant) ?: true
				is ForNode, is WhenNode, is KeyNode, is AwaitNode, is FunNode, is VariableNode -> false
			}
		}
	}
	return uses.takeIf { inert(file.markup, names) }
}
