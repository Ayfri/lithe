package io.github.ayfri.lithe.compiler

/**
 * What a component asks of the browser, from which a build tells what a page hydrates: a component that [own]s client code, or one that renders such
 * a component and gives it more than plain data, runs in the browser together with everything it renders.
 *
 * - [own] is true when the component reacts to something that happens in the browser: it listens, binds, takes a reference, mounts, waits for a value
 *   (`@await`), keeps a statement that uses a browser API, or reads a state a `.kt` file declares.
 * - [unknown] is true when it renders a name that isn't a component of the build, a Kotlin function that can hold any state.
 * - [uses] holds the qualified names of the components it renders, and [rich] those it gives a function, attributes for a rest prop or markup that takes
 *   parameters to, which can't be written in the page as data.
 * - [slots] holds those it gives markup without parameters to, which the page can hold as HTML for an island, see [SlotUse].
 * - [slotProps] are its own props of markup without parameters, which it can take from a server parent as an island.
 *
 * A component that is none of these only computes its markup from its props, so rendering it once at build time says everything it ever shows.
 */
class ClientUse(
	val own: Boolean,
	val unknown: Boolean,
	val uses: Set<String>,
	val rich: Set<String>,
	val slots: Map<String, SlotUse> = emptyMap(),
	val slotProps: Set<String> = emptySet(),
) {
	/** Whether the component can be the root of an island: whatever runs it needs its code in the browser, or may, depending on what its slots hold. */
	val candidate get() = own || unknown || rich.isNotEmpty() || slots.isNotEmpty()
}

/**
 * The markup a component gives to another one: the [props] it fills, `children` for what sits between the tags, and the qualified names of the
 * components the markup renders, [inside]. A server parent gives it to an island as the HTML it renders, when none of [inside] holds an island.
 */
class SlotUse(val props: Set<String>, val inside: Set<String>)

/**
 * What the components of a build, by qualified name with the [ClientUse] of each file of that name, ask of the browser. A component needs it when it asks
 * for it itself, renders a name the build doesn't know, or gives a function, attributes or markup with parameters to a component that needs it. Markup
 * without parameters is the exception: the page holds it as HTML for the island, unless it renders an island itself, since islands don't nest.
 */
class BrowserNeeds(private val named: Map<String, List<ClientUse>>) {
	private val browser = HashMap<String, Boolean>()
	private val island = HashMap<String, Boolean>()

	fun browser(name: String): Boolean = browser[name] ?: run {
		/** A component that renders itself, directly or not, doesn't need the browser because of that. */
		browser[name] = false
		named[name].orEmpty().any { use ->
			use.own || use.unknown || use.rich.any(::browser) || use.slots.any { (target, slot) ->
				browser(target) && (named[target].orEmpty().any { !it.slotProps.containsAll(slot.props) } || slot.inside.any(::holdsIsland))
			}
		}.also { browser[name] = it }
	}

	/** Whether [name] or a component it renders needs the browser. */
	private fun holdsIsland(name: String): Boolean = island[name] ?: run {
		island[name] = false
		(browser(name) || named[name].orEmpty().any { it.uses.any(::holdsIsland) }).also { island[name] = it }
	}
}

internal fun clientUse(source: LitheSource, file: LitheFile, script: List<Statement>, browser: BrowserCode, options: CompileOptions): ClientUse {
	val index = options.components.keys
	val uses = LinkedHashSet<String>()
	val rich = LinkedHashSet<String>()
	val slots = LinkedHashMap<String, Pair<MutableSet<String>, MutableSet<String>>>()
	var own = script.any { it !in browser.kept || it in browser.standIns } || readsSharedState(source.content, options.states)
	var unknown = false

	/** Every component that [nodes] render, the content they give included. */
	fun components(nodes: List<Node>): Sequence<String> = nodes.asSequence().flatMap { node ->
		val own = if (node is ComponentNode) listOfNotNull(resolveComponent(node.name, file.imports, source.packageName, index)) else emptyList()
		own.asSequence() + childLists(node).asSequence().flatMap(::components)
	}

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
						val children = node.children.takeIf { content -> content.any { it !is CommentNode && !(it is TextNode && it.value.isBlank()) } }
						val given = node.fills.filter { it.params == null }.associate { it.name to it.children } +
							listOfNotNull(children?.let { "children" to it })
						if (given.isNotEmpty()) {
							val slot = slots.getOrPut(name) { LinkedHashSet<String>() to LinkedHashSet() }
							slot.first += given.keys
							given.values.forEach { slot.second += components(it) }
						}
						if (node.fills.any { it.params != null } || node.rest != null || node.attributes.any(::givesFunction)) rich += name
					}
				}
				else -> Unit
			}
			for (children in childLists(node)) walk(children)
		}
	}
	walk(file.markup)
	return ClientUse(
		own, unknown, uses, rich, slots.mapValues { (_, slot) -> SlotUse(slot.first, slot.second) },
		file.props.filter(::isSlotProp).mapTo(LinkedHashSet()) { it.name },
	)
}

/** Whether [prop] is markup without parameters, `@Markup () -> Unit`, nullable or not: a server parent can give it to an island as HTML. */
internal fun isSlotProp(prop: Prop) = isMarkupType(prop.type.code) && SLOT_TYPE.matches(markupType(prop.type.code).replace(" ", ""))

private val SLOT_TYPE = Regex("\\(?\\(\\)->Unit\\)?\\??")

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
