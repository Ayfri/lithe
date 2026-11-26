package io.github.ayfri.lithe.compiler

/**
 * Checks what the parser leaves open: props, fills, attributes, markup the browser would parse into another tree than the one rendered (see
 * docs/runtime.md, "HTML that parses back to the same tree") and features the compiler does not emit yet. Rewrites the markup where the browser would.
 */
class Analyzer(private val source: LitheSource, private val diagnostics: Diagnostics) {
	/**
	 * Where a list of nodes ends up: [ancestors] are the enclosing element tags, [parent] is the element that receives the nodes, null at the root and in
	 * component content since only the component knows where it renders them. [names] are the declarations a tag can call, [top] is true outside every
	 * element and block.
	 */
	private data class Place(
		val ancestors: List<String> = emptyList(),
		val parent: String? = null,
		val names: Set<String> = emptySet(),
		val top: Boolean = false,
	) {
		fun declaring(declared: Iterable<String>) = copy(names = names + declared)
	}

	private var propNames = emptySet<String>()

	fun analyze(file: LitheFile): LitheFile {
		checkComponentName()
		checkProps(file.props)
		propNames = file.props.mapTo(HashSet()) { it.name }
		/** The parser reported what is wrong in the script, so this second reading stays silent. */
		val statements = Statements(source.content, KotlinScanner(source.content, Diagnostics(source)))
		val declared = file.script.flatMap(statements::split).flatMap { it.declares }
		val names = propNames + declared + file.imports.map { it.simpleName }
		return file.copy(markup = nodes(file.markup, Place(names = names, top = true)))
	}

	/** `@head` holds elements of the document head, which the browser finds and replaces one by one. */
	private fun headContent(nodes: List<Node>) {
		for (node in nodes) when (node) {
			is ElementNode -> headElement(node)
			is IfNode, is ForNode -> node.withChildren { it.also(::headContent) }
			is CommentNode, is ValNode -> Unit
			/** Whitespace is still there, it is collapsed after the checks. */
			is TextNode if node.value.isBlank() -> Unit
			else -> diagnostics.error(node.span, "`@head` only holds ${HEAD_ELEMENTS.joinToString { "`<$it>`" }}, `@if`, `@for` and `@val`")
		}
	}

	private fun headElement(element: ElementNode) {
		val tag = element.tag
		/** Static rendering writes the elements of `@head` at the end of the head, which is too late for these two. */
		val early = if (tag == "base") "<base>" else "<meta charset>".takeIf { tag == "meta" && element.attributes.any { it.name == "charset" } }
		if (early != null) {
			diagnostics.error(element.span, "`$early` goes in `resources/index.html` because the browser reads it before the rest of the head")
			return
		}
		if (tag !in HEAD_ELEMENTS) {
			diagnostics.error(element.span, "`<$tag>` isn't possible in `@head`, which holds ${HEAD_ELEMENTS.joinToString { "`<$it>`" }}")
			return
		}
		val errors = diagnostics.list.size
		checkDuplicates(element.attributes)
		if (element.children.any { it !is TextNode && it !is ExprNode }) diagnostics.error(element.span, "`<$tag>` only holds text in `@head`")
		for (attribute in element.attributes) {
			if (attribute !is StaticAttr && attribute !is ExprAttr && attribute !is InterpolatedAttr) {
				val described = if (attribute is SpreadAttr) "`{*...}`" else "`${attribute.name}`"
				diagnostics.error(attribute.span, "$described isn't possible in `@head`, whose elements only take attributes")
			} else if (attribute.name in HEAD_KEYS && attribute !is StaticAttr) {
				diagnostics.error(attribute.span, "`${attribute.name}` has to be constant in `@head` because it tells which elements replace one another")
			}
		}
		fun constant(name: String) = element.attributes.firstOrNull { it.name == name } as? StaticAttr
		/** The keys of the runtime, see `headKey`. */
		val keyed = tag == "title" || tag == "meta" && META_KEYS.any { constant(it) != null } ||
			tag == "link" && constant("rel")?.value.equals("canonical", ignoreCase = true)
		/** An element that already has an error would only get a second one about the same attribute. */
		if (diagnostics.list.size == errors && !keyed && !element.isStatic()) diagnostics.error(
			element.span,
			"a `<$tag>` that changes isn't possible here yet because the browser finds the server element by its content, only `<title>`, " +
				"`<meta>` with a `name`, `property` or `http-equiv` and the canonical `<link>` can hold Kotlin values",
		)
	}

	private fun checkComponentName() {
		val name = source.componentName
		val span = Span(0, 0)
		if (!COMPONENT_NAME.matches(name)) diagnostics.error(span, "the file name `$name` must be an uppercase identifier because it names the component")
		else if (name in RESERVED_NAMES) diagnostics.error(span, "`$name` is reserved by the runtime, rename the file")
	}

	private fun checkProps(props: List<Prop>) {
		val names = HashSet<String>()
		for (prop in props) if (!names.add(prop.name)) diagnostics.error(prop.span, "duplicate prop `${prop.name}`")
		props.firstOrNull { it.name == "key" && isMarkupType(it.type.code) }?.let {
			diagnostics.error(it.span, "a children prop can't be called `key` because `@key` is a block, rename it")
		}
		for (prop in props.filter { it.mutable }) {
			val callback = changeCallback(prop.name)
			props.firstOrNull { it.name == callback }?.let { diagnostics.error(it.span, "`$callback` is the change callback generated for `prop var ${prop.name}`") }
		}
	}

	/** A `@val` is visible to the nodes after it. */
	private fun nodes(list: List<Node>, place: Place): List<Node> {
		var scope = place
		return list.map { child -> node(child, scope).also { if (it is ValNode) scope = scope.declaring(listOf(it.name)) } }
	}

	private fun node(source: Node, place: Place): Node {
		val node = if (source is ElementNode && callsVariable(source, place)) variable(source) else source
		place.parent?.let { checkChild(node, it) }
		val inside = place.copy(top = false)
		when (node) {
			is ElementNode -> return element(node, place)
			is ComponentNode -> {
				component(node)
				val content = inside.copy(parent = null)
				val fills = node.fills.map { it.copy(children = nodes(it.children, content.declaring(identifiers(it.params?.code)))) }
				return node.copy(children = nodes(node.children, content), fills = fills)
			}
			is ForNode -> {
				val items = identifiers(LOOP_HEADER.find(node.header.code)?.groupValues?.get(1))
				return node.copy(children = nodes(node.children, inside.declaring(items)), empty = nodes(node.empty, inside))
			}
			is HeadNode -> {
				if (place.top) headContent(node.children)
				else diagnostics.error(node.span, "`@head` goes at the top level of the markup, outside every element and block, put a condition inside it")
				return node
			}
			is RenderNode -> if (node.name !in propNames) {
				diagnostics.error(node.span, "`@${node.name}` renders a prop and this component declares none named `${node.name}`, to write the text use `{\"@\"}` or `@raw`")
			}
			is HtmlNode -> diagnostics.error(node.span, "`@html` must be the only child of an element because it replaces the whole content of that element")
			is AwaitNode -> diagnostics.error(node.span, "`@await` isn't possible yet because the compiler doesn't emit it before phase 2")
			is TextNode, is ExprNode, is CommentNode, is IfNode, is KeyNode, is ValNode, is VariableNode -> Unit
		}
		return node.withChildren { nodes(it, inside) }
	}

	private fun identifiers(pattern: String?) = pattern?.let { code -> IDENTIFIER.findAll(code).map { it.value }.toList() }.orEmpty()

	/** The names of HTML win over declarations, and where no component can render, or with `@raw`, a tag is an element too. */
	private fun callsVariable(element: ElementNode, place: Place) =
		element.tag in place.names && element.tag !in HTML_ELEMENTS && !element.rawText && place.ancestors.none { it in STATIC_ONLY }

	private fun variable(element: ElementNode): VariableNode {
		val name = element.tag
		checkDuplicates(element.attributes)
		if (element.children.any { it !is CommentNode && !(it is TextNode && it.value.isBlank()) }) {
			diagnostics.error(element.span, "`<$name>` calls the variable `$name`, so it takes no content")
		}
		for (attribute in element.attributes) {
			if (attribute is BindAttr || attribute is SpreadAttr || attribute is ThisAttr || attribute is StyleAttr) {
				val described = if (attribute is SpreadAttr) "`{*...}`" else "`${attribute.name}`"
				diagnostics.error(attribute.span, "$described isn't possible on `<$name>` because it calls a variable, which takes its attributes as arguments")
			}
		}
		return VariableNode(name, element.attributes, element.span)
	}

	/** The nodes the HTML parser moves out of [parent], or reads as plain text there. Blocks are transparent, their content is checked on its own. */
	private fun checkChild(node: Node, parent: String) {
		if (parent in TEXT_ONLY && (node is ElementNode || node is CommentNode || node is ComponentNode || node is VariableNode)) {
			diagnostics.error(node.span, "`<$parent>` only holds text because the browser reads its content as text")
		}
		val allowed = TABLE_CHILDREN[parent] ?: return
		val isText = node is ExprNode || node is TextNode && node.value.isNotBlank()
		if (isText) diagnostics.error(node.span, "text can't sit directly in `<$parent>` because the browser moves it out of the table")
		if (node is ElementNode && node.tag !in allowed) {
			diagnostics.error(node.span, "`<${node.tag}>` can't sit directly in `<$parent>` because the browser would build another tree than the one rendered")
		}
	}

	private fun element(element: ElementNode, place: Place): ElementNode {
		val tag = element.tag
		checkDuplicates(element.attributes)
		checkNesting(element, place)
		if (tag in STATIC_ONLY && place.ancestors.none { it in STATIC_ONLY } && !element.isStatic()) {
			diagnostics.error(
				element.span,
				if (tag == "noscript" || tag == "template") "dynamic content inside `<$tag>` isn't possible because it is not part of the DOM tree"
				else "Dynamic ${if (tag == "svg") "SVG" else "MathML"} isn't possible yet because its elements need `createElementNS`",
			)
		}
		checkBindings(element)
		if ((tag == "textarea" || tag == "select") && element.attributes.any { it.name == "value" && it !is BindAttr }) {
			val instead = if (tag == "textarea") "write it as the content or bind it with `@@value`" else "set `selected` on its option"
			diagnostics.error(element.span, "`<$tag>` has no `value` attribute, $instead")
		}
		for (event in element.attributes.filterIsInstance<EventAttr>()) {
			if ('-' in event.event) {
				diagnostics.error(event.span, "`@${event.event}` isn't possible yet because custom events need `addEventListener`, which the runtime doesn't use")
			}
		}

		val children = if (tag == "table") insertTbody(element.children) else element.children
		val inner = Place(place.ancestors + tag, tag, place.names)
		val content = children.filterNot { it is TextNode && it.value.isBlank() }
		val html = content.singleOrNull() as? HtmlNode
		return element.copy(children = if (html != null) listOf(html) else nodes(children, inner))
	}

	private fun checkNesting(element: ElementNode, place: Place) {
		val tag = element.tag
		fun error(reason: String) = diagnostics.error(element.span, "$reason, so the page would not match what was rendered")
		if (tag in NO_NESTING && tag in place.ancestors) error("`<$tag>` can't sit inside another `<$tag>` because the browser splits them")
		if (tag in PARAGRAPH_CLOSERS && "p" in place.ancestors) error("`<$tag>` can't sit inside `<p>` because the browser closes the paragraph before it")
		AUTO_CLOSED[tag]?.let { (closed, boundaries) ->
			val open = place.ancestors.asReversed().takeWhile { it !in boundaries }.firstOrNull { it in closed }
			if (open != null) error("`<$tag>` can't sit inside `<$open>` because the browser closes `<$open>` before it")
		}
		if (tag in HEADINGS && place.parent in HEADINGS) error("`<$tag>` can't sit inside `<${place.parent}>` because the browser closes the heading before it")
		val parents = REQUIRED_PARENTS[tag]
		if (parents != null && place.parent != null && place.parent !in parents && place.parent !in TABLE_CHILDREN) {
			error("`<$tag>` must sit in ${parents.joinToString(" or ") { "`<$it>`" }} because the browser drops or moves it elsewhere")
		}
	}

	private fun checkBindings(element: ElementNode) {
		for (bind in element.attributes.filterIsInstance<BindAttr>()) {
			val event = BIND_EVENTS[bind.property]
			val type = (element.attributes.firstOrNull { it.name == "type" } as? StaticAttr)?.value?.lowercase()
			val supported = when (bind.property) {
				"value" -> element.tag == "textarea" || element.tag == "input" && type != "checkbox" && type != "radio" && type != "file"
				"checked" -> element.tag == "input" && type == "checkbox"
				else -> false
			}
			if (event == null) diagnostics.error(bind.span, "`@@${bind.property}` isn't possible yet because only `@@value` and `@@checked` are implemented")
			else if (!supported) {
				diagnostics.error(bind.span, "`@@${bind.property}` isn't possible here yet because only text inputs and `<textarea>` bind `value`, and checkboxes bind `checked`")
			} else if (element.attributes.any { it is EventAttr && it.event == event }) {
				diagnostics.error(bind.span, "`@@${bind.property}` and `@$event` can't be on the same element because the binding already owns the `$event` listener")
			} else if (element.attributes.any { it.name == bind.property }) {
				diagnostics.error(bind.span, "`@@${bind.property}` and `${bind.property}` can't be on the same element because the binding already sets it")
			} else if (element.tag == "textarea" && element.children.any { !(it is TextNode && it.value.isBlank()) }) {
				diagnostics.error(bind.span, "`@@value` can't be on a `<textarea>` with content because the binding already sets it")
			}
		}
	}

	private fun component(component: ComponentNode) {
		checkDuplicates(component.attributes)
		for (attribute in component.attributes) {
			val name = when (attribute) {
				is StaticAttr, is ExprAttr, is InterpolatedAttr -> attribute.name
				is EventAttr -> attribute.event
				is BindAttr -> attribute.property
				is SpreadAttr, is ThisAttr, is StyleAttr, is RawAttr -> {
					val described = if (attribute is SpreadAttr) "`{*...}`" else "`${attribute.name}`"
					diagnostics.error(attribute.span, "$described isn't possible on a component because a component is not an element")
					continue
				}
			}
			if (!PROP_NAME.matches(name)) diagnostics.error(attribute.span, "`$name` isn't a valid prop name because a prop is a Kotlin identifier")
		}

		val names = HashSet<String>()
		for (fill in component.fills) {
			if (!names.add(fill.name)) diagnostics.error(fill.span, "`${fill.name}` is filled twice")
			if (component.attributes.any { propName(it) == fill.name }) diagnostics.error(fill.span, "`${fill.name}` is given both as an attribute and as a fill")
		}
		if ("children" in names && component.children.any { !(it is TextNode && it.value.isBlank()) }) {
			diagnostics.error(component.span, "the default children are given twice, by a `{ params -> }` lambda and by loose content")
		}
	}

	private fun propName(attribute: Attribute) = when (attribute) {
		is EventAttr -> attribute.event
		is BindAttr -> attribute.property
		else -> attribute.name
	}

	private fun checkDuplicates(attributes: List<Attribute>) {
		val names = HashSet<String>()
		for (attribute in attributes) {
			if (attribute !is SpreadAttr && !names.add(attribute.name)) diagnostics.error(attribute.span, "duplicate attribute `${attribute.name}`")
		}
	}

	/** The browser wraps rows that sit directly in a `<table>` in a `<tbody>`, so the rendered tree gets the same one. */
	private fun insertTbody(children: List<Node>): List<Node> {
		val first = children.indexOfFirst(::startsRows)
		if (first < 0) return children
		val end = (first + 1 until children.size).firstOrNull { (children[it] as? ElementNode)?.tag in ROW_SECTIONS } ?: children.size
		val rows = children.subList(first, end)
		val tbody = ElementNode("tbody", emptyList(), rows.toList(), false, Span(rows.first().span.start, rows.last().span.end))
		return children.take(first) + tbody + insertTbody(children.drop(end))
	}

	private fun startsRows(node: Node): Boolean = when (node) {
		is ElementNode -> node.tag == "tr"
		is IfNode -> node.branches.any { branch -> branch.children.any(::startsRows) }
		is ForNode -> node.children.any(::startsRows) || node.empty.any(::startsRows)
		is KeyNode -> node.children.any(::startsRows)
		else -> false
	}

	private companion object {
		val COMPONENT_NAME = Regex("[A-Z][A-Za-z0-9_]*")
		val PROP_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
		val RESERVED_NAMES = setOf("Text", "Element", "StaticHtml", "Comment", "RawElement", "Choose", "Each", "Key", "Head", "Ui", "Markup")
		val IDENTIFIER = Regex("[A-Za-z_]\\w*")
		val HEAD_ELEMENTS = setOf("title", "meta", "link", "script", "style")
		val META_KEYS = setOf("name", "property", "http-equiv")
		val HEAD_KEYS = META_KEYS + "rel"
		val NO_NESTING = setOf("a", "button", "form")
		val STATIC_ONLY = setOf("noscript", "template", "svg", "math")
		val ROW_SECTIONS = setOf("thead", "tbody", "tfoot", "caption", "colgroup")
		/** A radio only hears `change` when it gets checked, so binding it would never see it unchecked. */
		val BIND_EVENTS = mapOf("value" to "input", "checked" to "change")
		val TEXT_ONLY = setOf("textarea", "title")
		val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")

		/** A start tag closes the open elements of the first set, unless one of the second set sits in between. */
		val AUTO_CLOSED = mapOf(
			"li" to (setOf("li") to setOf("ul", "ol", "menu")),
			"dt" to (setOf("dt", "dd") to setOf("dl")),
			"dd" to (setOf("dt", "dd") to setOf("dl")),
			"option" to (setOf("option") to setOf("select", "datalist")),
		)
		val REQUIRED_PARENTS = mapOf(
			"tr" to listOf("tbody", "thead", "tfoot", "table", "template"),
			"td" to listOf("tr", "template"),
			"th" to listOf("tr", "template"),
		)

		/** The elements the parser keeps directly in each part of a table, rows directly in `<table>` get a `<tbody>`. */
		val TABLE_CHILDREN = buildMap {
			val scripting = setOf("script", "template", "style")
			put("table", scripting + ROW_SECTIONS + "tr")
			for (section in listOf("tbody", "thead", "tfoot")) put(section, scripting + "tr")
			put("tr", scripting + "td" + "th")
			put("colgroup", scripting + "col")
		}

		/** The start tags that make the HTML parser close an open `<p>`. */
		val PARAGRAPH_CLOSERS = setOf(
			"address", "article", "aside", "blockquote", "center", "dd", "details", "dialog", "dir", "div", "dl", "dt", "fieldset", "figcaption", "figure", "footer",
			"form", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hgroup", "hr", "li", "listing", "main", "menu", "nav", "ol", "p", "pre", "search", "section",
			"summary", "table", "ul",
		)
	}
}

/** `item in`, `item: Type in` or `(a, b) in`, the rest of the header is the items. */
internal val LOOP_HEADER = Regex("^\\s*(\\([^)]*\\)|[A-Za-z_]\\w*)(\\s*:[^)]*?)?\\s+in\\s+")

/** The callback a `prop var` generates next to its value, `value` gives `onValueChange`. */
internal fun changeCallback(prop: String) = "on${prop.replaceFirstChar { it.uppercase() }}Change"
