package io.github.ayfri.lithe.compiler

/**
 * What a component asks of the browser, from which a build tells what a page hydrates: a component that [own]s client code, or one that renders such
 * a component and gives it more than plain data, runs in the browser together with everything it renders.
 *
 * - [own] is true when the component reacts to something that happens in the browser: it listens, binds, takes a reference, mounts, waits for a value
 *   (`@await`) in a page rendered at build time, keeps a statement that uses a browser API, or reads a state a `.kt` file declares.
 * - [unknown] is true when it renders a name that isn't a component of the build, a Kotlin function that can hold any state.
 * - [uses] holds the qualified names of the components it renders, and [rich] those it gives a function, attributes for a rest prop or markup that takes
 *   parameters to, which can't be written in the page as data.
 * - [slots] holds those it gives markup without parameters to, which the page can hold as HTML for an island, see [SlotUse].
 * - [slotProps] are its own props of markup without parameters, which it can take from a server parent as an island.
 * - [renders] holds [uses] and the components its Kotlin names, which a lambda or a function of its script can render: a build keeps the styles of these.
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
	val renders: Set<String> = uses,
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

/**
 * The components of [named] a page can show, whose styles it needs: its [root] component, the components [kotlinNames] holds by their simple name, since a
 * function of a `.kt` file can render one anywhere, and everything these render, directly or not, see [ClientUse.renders]. A server has no root: its routes
 * are `.kt` code.
 */
fun renderedComponents(named: Map<String, List<ClientUse>>, root: String?, kotlinNames: Set<String>): Set<String> {
	val rendered = LinkedHashSet<String>()
	fun visit(name: String) {
		if (rendered.add(name)) for (use in named[name].orEmpty()) use.renders.forEach(::visit)
	}
	root?.let(::visit)
	for (name in named.keys) if (name.substringAfterLast('.') in kotlinNames) visit(name)
	return rendered
}

internal fun clientUse(
	source: LitheSource,
	file: LitheFile,
	script: List<Statement>,
	scanner: KotlinScanner,
	browser: BrowserCode,
	stylesheet: Stylesheet?,
	options: CompileOptions,
): ClientUse {
	val index = options.components.keys
	val uses = LinkedHashSet<String>()
	val rich = LinkedHashSet<String>()
	val slots = LinkedHashMap<String, Pair<MutableSet<String>, MutableSet<String>>>()
	val reads = kotlinReads(source.content, scanner, file, script, stylesheet)
	var own = script.any { it !in browser.kept || it in browser.standIns } || readsSharedState(file, reads, options.states)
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
				is AwaitNode -> if (!options.perRequest) own = true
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
						val functions = options.components[name]?.functions.orEmpty()
						if (node.fills.any { it.params != null } || node.rest != null || node.attributes.any { givesFunction(it, functions) }) rich += name
					}
				}
				else -> Unit
			}
			for (children in childLists(node)) walk(children)
		}
	}
	walk(file.markup)
	/** By simple name, whatever the package: a name the file doesn't resolve keeps a style that isn't needed, never drops one that is. */
	val named = index.filter { it.substringAfterLast('.') in reads } + file.imports.filter { it.simpleName in reads && it.path in index }.map { it.path }
	return ClientUse(
		own, unknown, uses, rich, slots.mapValues { (_, slot) -> SlotUse(slot.first, slot.second) },
		file.props.filter(::isSlotProp).mapTo(LinkedHashSet()) { it.name }, uses + named,
	)
}

/** Whether [prop] is markup without parameters, `@Markup () -> Unit`, nullable or not: a server parent can give it to an island as HTML. */
internal fun isSlotProp(prop: Prop) = isMarkupType(prop.type.code) && SLOT_TYPE.matches(markupType(prop.type.code).replace(" ", ""))

private val SLOT_TYPE = Regex("\\(?\\(\\)->Unit\\)?\\??")

/**
 * Whether [attribute] hands a function to a component, which the browser can't be given as data: a lambda, a function reference, or anything but `null` for
 * one of its [functions].
 */
private fun givesFunction(attribute: Attribute, functions: Set<String>) = attribute is ExprAttr &&
	attribute.expr.code.trim().let { FUNCTION.containsMatchIn(it) || attribute.name in functions && it != "null" }

private val FUNCTION = Regex("^\\{|::")

/**
 * The names the Kotlin of the component reads: its script, the defaults of its props, the values of its style blocks and the Kotlin of its markup. The
 * text of the markup, its CSS and its comments don't count, so `<h1>Settings</h1>` doesn't name the object `Settings`.
 */
private fun kotlinReads(text: String, scanner: KotlinScanner, file: LitheFile, script: List<Statement>, stylesheet: Stylesheet?): Set<String> {
	val code = script.map { it.code } + file.props.mapNotNull { it.default } +
		stylesheet?.variables.orEmpty().flatMap { variable -> variable.parts.flatMap { (it as? VariablePart.Value)?.value?.items.orEmpty() } }
	return markupReads(file.markup, text, scanner) + code.flatMap { kotlin -> scanner.references(kotlin.span).map { text.at(it) } }
}

/**
 * Whether the component [reads] a state the `.kt` files declare at the top level or in an object, or a function that reads one: the component follows
 * that state in the browser. An import alias of such a name names it too.
 */
private fun readsSharedState(file: LitheFile, reads: Set<String>, states: StateDeclarations): Boolean {
	val shared = states.topLevel + states.objects.filter { states.classes[it].orEmpty().isNotEmpty() } + states.readers
	if (shared.isEmpty()) return false
	val names = shared + file.imports.filter { it.path.substringAfterLast('.') in shared }.map { it.simpleName }
	return reads.any { it in names }
}

/**
 * The names [nodes] read: the references of their Kotlin, and the names a variable tag, a render or a style shorthand reads. Their text stays out, since
 * scanned as Kotlin, the `'` of `didn't` starts a char literal and the `//` of a URL a comment.
 */
internal fun markupReads(nodes: List<Node>, text: String, scanner: KotlinScanner): Set<String> {
	val names = HashSet<String>()
	walkMarkup(nodes, { names += it }) { code, _ -> scanner.references(code.span).mapTo(names) { text.at(it) } }
	return names
}

/**
 * Gives [read] each piece of Kotlin of [nodes], and [name] the names the markup reads without Kotlin, those of a variable tag, a render or a style
 * shorthand. `once` is true for what doesn't run again each time the page reads it: a handler, a `@mount` block, the target of a binding and the value of a
 * `@val`.
 */
internal fun walkMarkup(nodes: List<Node>, name: (String) -> Unit = {}, read: (code: Kotlin, once: Boolean) -> Unit) {
	fun kotlin(code: Kotlin?, once: Boolean = false) {
		if (code != null) read(code, once)
	}
	fun attributes(list: List<Attribute>) = list.forEach {
		when (it) {
			is StaticAttr, is RawAttr -> Unit
			is ExprAttr -> kotlin(it.expr)
			is InterpolatedAttr -> it.parts.forEach { part -> if (part is ValuePart.Expr) kotlin(part.expr) }
			is ListAttr -> it.items.forEach { item -> kotlin(item) }
			is SpreadAttr -> kotlin(it.expr)
			is EventAttr -> kotlin(it.body, once = true)
			is BindAttr -> kotlin(it.target, once = true)
			is ThisAttr -> kotlin(it.body, once = true)
			is StyleAttr -> it.entries.forEach { entry ->
				when (entry) {
					is StyleEntry.Expr -> kotlin(entry.expr)
					is StyleEntry.Shorthand -> name(entry.ident)
				}
			}
		}
	}
	fun walk(list: List<Node>): Unit = list.forEach { node ->
		when (node) {
			is TextNode, is CommentNode -> Unit
			is ExprNode -> kotlin(node.expr)
			is HtmlNode -> kotlin(node.expr)
			is RenderNode -> {
				name(node.name)
				kotlin(node.args)
			}
			is ElementNode -> {
				kotlin(node.dynamic)
				attributes(node.attributes)
				walk(node.children)
			}
			is ComponentNode -> {
				attributes(node.attributes + node.rest?.attributes.orEmpty())
				walk(node.children)
				node.fills.forEach { walk(it.children) }
			}
			is VariableNode -> {
				name(node.name)
				attributes(node.attributes)
			}
			is IfNode -> node.branches.forEach {
				kotlin(it.condition)
				walk(it.children)
			}
			is ForNode -> {
				kotlin(node.header)
				kotlin(node.key)
				walk(node.children)
				walk(node.empty)
			}
			is KeyNode -> {
				kotlin(node.value)
				walk(node.children)
			}
			is WhenNode -> {
				kotlin(node.subject)
				node.branches.forEach {
					kotlin(it.condition)
					walk(it.children)
				}
			}
			is ValNode -> kotlin(node.value, once = true)
			is FunNode -> {
				node.params.forEach { kotlin(it.default) }
				walk(node.children)
			}
			is AwaitNode -> {
				kotlin(node.header)
				walk(node.children)
				walk(node.pending.orEmpty())
				node.catch?.let { walk(it.children) }
			}
			is TryNode -> {
				walk(node.children)
				node.catch?.let { walk(it.children) }
			}
			is HeadNode -> walk(node.children)
		}
	}
	walk(nodes)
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
