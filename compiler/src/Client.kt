package io.github.ayfri.lithe.compiler

/**
 * What a component asks of the browser, from which a build tells what a page hydrates: a component that [own]s client code, or one that renders such
 * a component and gives it more than plain data, runs in the browser together with everything it renders.
 *
 * - [own] is true when the component reacts to something that happens in the browser: it listens, binds, takes a reference, mounts, waits for a value
 *   (`@await`), keeps a statement that uses a browser API, or reads a state a `.kt` file declares.
 * - [unknown] is true when it renders a name that isn't a component of the build, a Kotlin function that can hold any state.
 * - [uses] holds the qualified names of the components it renders, and [rich] those it gives content, a function or attributes for a rest prop to, which
 *   can't be written in the page as data.
 *
 * A component that is none of these only computes its markup from its props, so rendering it once at build time says everything it ever shows.
 */
class ClientUse(val own: Boolean, val unknown: Boolean, val uses: Set<String>, val rich: Set<String>) {
	/** Whether the component can be the root of an island: whatever runs it needs its code in the browser. */
	val candidate get() = own || unknown || rich.isNotEmpty()
}

internal fun clientUse(source: LitheSource, file: LitheFile, script: List<Statement>, browser: BrowserCode, options: CompileOptions): ClientUse {
	val index = options.components.keys
	val uses = LinkedHashSet<String>()
	val rich = LinkedHashSet<String>()
	var own = script.any { it !in browser.kept || it in browser.standIns } || readsSharedState(source.content, options.states)
	var unknown = false

	fun walk(nodes: List<Node>) {
		for (node in nodes) {
			val attributes = when (node) {
				is ElementNode -> node.attributes
				is ComponentNode -> node.attributes + node.rest?.attributes.orEmpty()
				is VariableNode -> node.attributes
				else -> emptyList()
			}
			if (attributes.any { it is EventAttr || it is BindAttr || it is ThisAttr }) own = true
			when (node) {
				is AwaitNode -> own = true
				is VariableNode -> if (node.composable) own = true
				is ComponentNode -> {
					val name = resolveComponent(node.name, file.imports, source.packageName, index)
					if (name == null) unknown = true
					else {
						uses += name
						val content = node.children.any { it !is CommentNode } || node.fills.isNotEmpty()
						if (content || node.rest != null || node.attributes.any(::givesFunction)) rich += name
					}
				}
				else -> Unit
			}
			for (children in childLists(node)) walk(children)
		}
	}
	walk(file.markup)
	return ClientUse(own, unknown, uses, rich)
}

/** Whether [attribute] hands a function to a component: a lambda or a function reference, which the browser can't be given as data. */
private fun givesFunction(attribute: Attribute) = attribute is ExprAttr && FUNCTION.containsMatchIn(attribute.expr.code.trim())

private val FUNCTION = Regex("^\\{|::")

/**
 * The names of the state the `.kt` files declare at the top level or in an object, and of the functions that read one: a component that names one follows
 * that state in the browser.
 */
private fun readsSharedState(text: String, states: StateDeclarations): Boolean {
	val names = states.topLevel + states.objects.filter { states.classes[it].orEmpty().isNotEmpty() } + states.readers
	if (names.isEmpty()) return false
	return Regex("\\b(?:${names.joinToString("|") { Regex.escape(it) }})\\b").containsMatchIn(text)
}

private fun childLists(node: Node): List<List<Node>> = when (node) {
	is ElementNode -> listOf(node.children)
	is ComponentNode -> listOf(node.children) + node.fills.map { it.children }
	is IfNode -> node.branches.map { it.children }
	is ForNode -> listOf(node.children, node.empty)
	is KeyNode -> listOf(node.children)
	is WhenNode -> node.branches.map { it.children }
	is AwaitNode -> listOfNotNull(node.children, node.pending, node.catch?.children)
	is TryNode -> listOfNotNull(node.children, node.catch?.children)
	is HeadNode -> listOf(node.children)
	is FunNode -> listOf(node.children)
	is TextNode, is ExprNode, is CommentNode, is HtmlNode, is RenderNode, is ValNode, is VariableNode -> emptyList()
}
