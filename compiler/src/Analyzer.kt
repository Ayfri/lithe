package io.github.ayfri.lithe.compiler

/**
 * Checks what the parser leaves open: props, fills, attributes, markup the browser would parse into another tree than the one rendered (see
 * docs/runtime.md, "HTML that parses back to the same tree") and features the compiler does not emit yet. Rewrites the markup where the browser would.
 */
class Analyzer(private val source: LitheSource, private val diagnostics: Diagnostics, private var states: StateDeclarations = StateDeclarations()) {
	/**
	 * Where a list of nodes ends up: [ancestors] are the enclosing element tags, [parent] is the element that receives the nodes, null at the root and in
	 * component content since only the component knows where it renders them. [names] are what the file declares, [markup] the ones a tag can render,
	 * [locals] the ones of the markup, [functions] the `@fun` among them, [types] the class of a name when it is written down, and [top] is true outside
	 * every element and block.
	 */
	private data class Place(
		val ancestors: List<String> = emptyList(),
		val parent: String? = null,
		val names: Set<String> = emptySet(),
		val markup: Set<String> = emptySet(),
		val locals: Set<String> = emptySet(),
		val functions: Set<String> = emptySet(),
		val types: Map<String, String> = emptyMap(),
		val top: Boolean = false,
	) {
		/** [declared] shadow what had their names, and [type] is the class of a single one. */
		fun declaring(declared: Collection<String>, type: String? = null): Place {
			if (declared.isEmpty()) return this
			val shadowed = declared.toSet()
			val known = types - shadowed
			val types = if (type == null) known else known + (declared.single() to type)
			return copy(names = names + declared, markup = markup - shadowed, locals = locals + declared, functions = functions - shadowed, types = types)
		}

		/** A declaration of the markup, which a tag renders when its [type] is a `@Markup` one. */
		fun value(name: String, type: String?, className: String?) = declaring(listOf(name), className).let {
			if (type == null || !isMarkupType(type)) it else it.copy(markup = it.markup + name)
		}

		fun function(name: String) = declaring(listOf(name)).let { it.copy(markup = it.markup + name, functions = it.functions + name) }
	}

	private var propNames = emptySet<String>()
	private var markupProps = emptySet<String>()

	/** The statements of the script, set by [analyze]. */
	var script = emptyList<Statement>()
		private set

	fun analyze(file: LitheFile): LitheFile {
		checkComponentName()
		checkProps(file.props)
		propNames = file.props.mapTo(HashSet()) { it.name }
		markupProps = file.props.filter { isMarkupType(it.type.code) }.mapTo(HashSet()) { it.name }
		/** The parser reported what is wrong in the script, so this second reading stays silent. */
		val scanner = KotlinScanner(source.content, Diagnostics(source))
		script = file.script.flatMap(Statements(source.content, scanner)::split)
		states += stateDeclarations(source.content, scanner, script)
		val types = HashMap<String, String>()
		for (prop in file.props) className(prop.type.code)?.let { types[prop.name] = it }
		for (statement in script) TYPED_DECLARATION.matchAt(statement.declaration, 0)?.let { match ->
			val type = match.groups[2]?.value ?: match.groups[3]?.value
			if (type != null) types[match.groupValues[1]] = type.substringAfterLast('.')
		}
		val names = propNames + script.flatMap { it.declares } + file.imports.map { it.simpleName }
		val markup = markupProps + script.filter(::declaresMarkup).flatMap { it.declares }
		bindable = file.props.filter { it.mutable }.map { it.name }.toSet()
		return file.copy(markup = nodes(file.markup, Place(names = names, markup = markup, types = types, top = true)))
	}

	/** The `prop var` names, which a binding assigns like the state variables. */
	private var bindable = emptySet<String>()

	private fun className(type: String) = CLASS_NAME.matchEntire(type.trim())?.groupValues?.get(1)

	/**
	 * What `::name` or `receiver::name` binds, or null when the reference is a plain value: a binding needs a `prop var`, or a variable the compiler knows
	 * to be a `var` by `state` or `derived`, which for a property takes the class of its receiver.
	 */
	private fun bindingTarget(code: String, place: Place): String? {
		val (receiver, name) = REFERENCE.matchEntire(code)?.destructured ?: return null
		if (receiver.isEmpty()) return name.takeIf { it !in place.locals && (it in bindable || it in states.topLevel) }
		val type = place.types[receiver] ?: receiver.takeIf { it in states.objects }
		return "$receiver.$name".takeIf { name in states.classes[type].orEmpty() }
	}

	/** An attribute of an element as written, turned into the binding or the style declarations it stands for. */
	private fun elementAttribute(attribute: Attribute, place: Place): Attribute {
		val items = when (attribute) {
			is ExprAttr -> listOf(attribute.expr)
			is ListAttr -> attribute.items
			else -> return attribute
		}
		/** `{style}` is the attribute with the value of the variable, any other `style={...}` lists declarations. */
		if (attribute.name == "style" && items.singleOrNull()?.code != "style") return StyleAttr(items.map(::styleEntry), attribute.span)
		if (attribute !is ExprAttr || !REFERENCE.matches(attribute.expr.code)) return attribute
		val target = bindingTarget(attribute.expr.code, place)
		if (target != null) return BindAttr(attribute.name, Kotlin(target, attribute.expr.span), attribute.span)
		diagnostics.error(
			attribute.span,
			"`${attribute.name}={${attribute.expr.code}}` can't bind: only a `prop var`, a `var` by `state` or `derived`, or such a property of a class or " +
				"`object` the compiler can tell from the receiver, is bound",
		)
		return attribute
	}

	private fun styleEntry(item: Kotlin) = if (!IDENTIFIER.matches(item.code)) StyleEntry.Expr(item)
	else StyleEntry.Shorthand(item.code, item.code.replace(UPPERCASE) { "-" + it.value.lowercase() })

	/** `<head>` holds elements of the document head, which the browser finds and replaces one by one. */
	private fun headContent(nodes: List<Node>) {
		for (node in nodes) when (node) {
			is ElementNode -> headElement(node)
			is IfNode, is ForNode, is WhenNode -> node.withChildren { it.also(::headContent) }
			is CommentNode, is ValNode -> Unit
			/** Whitespace is still there, it is collapsed after the checks. */
			is TextNode if node.value.isBlank() -> Unit
			is AwaitNode -> diagnostics.error(node.span, "`@await` isn't possible in `<head>`, put the `<head>` in a component inside the `@await`")
			else -> diagnostics.error(node.span, "`<head>` only holds ${HEAD_ELEMENTS.joinToString { "`<$it>`" }}, `@if`, `@when`, `@for` and `@val`")
		}
	}

	private fun headElement(element: ElementNode) {
		val tag = element.tag
		/** Static rendering writes the elements of `<head>` at the end of the head, which is too late for these two. */
		val early = if (tag == "base") "<base>" else "<meta charset>".takeIf { tag == "meta" && element.attributes.any { it.name == "charset" } }
		if (early != null) {
			diagnostics.error(element.span, "`$early` goes in `resources/index.html` because the browser reads it before the rest of the head")
			return
		}
		if (tag !in HEAD_ELEMENTS) {
			diagnostics.error(element.span, "`<${element.label}>` isn't possible in `<head>`, which holds ${HEAD_ELEMENTS.joinToString { "`<$it>`" }}")
			return
		}
		val errors = diagnostics.list.size
		checkDuplicates(element.attributes)
		if (element.children.any { it !is TextNode && it !is ExprNode }) diagnostics.error(element.span, "`<$tag>` only holds text in `<head>`")
		for (attribute in element.attributes) {
			if (attribute !is StaticAttr && attribute !is ExprAttr && attribute !is InterpolatedAttr && attribute !is ListAttr) {
				val described = if (attribute is SpreadAttr) "`{*...}`" else "`${attribute.name}`"
				diagnostics.error(attribute.span, "$described isn't possible in `<head>`, whose elements only take attributes")
			} else if (attribute.name in HEAD_KEYS && attribute !is StaticAttr) {
				diagnostics.error(attribute.span, "`${attribute.name}` has to be constant in `<head>` because it tells which elements replace one another")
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
		for (prop in props.filter { it.name in BLOCK_PROPS && isMarkupType(it.type.code) }) {
			diagnostics.error(prop.span, "a children prop can't be called `${prop.name}` because `@${prop.name}` is a block, rename it")
		}
		for (prop in props.filter { it.mutable }) {
			val callback = changeCallback(prop.name)
			props.firstOrNull { it.name == callback }?.let { diagnostics.error(it.span, "`$callback` is the change callback generated for `prop var ${prop.name}`") }
		}
	}

	/** A `@val` is visible to the nodes after it, a `@fun` to its whole list. */
	private fun nodes(list: List<Node>, place: Place): List<Node> {
		val functions = HashSet<String>()
		for (function in list.filterIsInstance<FunNode>()) {
			if (!functions.add(function.name)) diagnostics.error(function.span, "`@fun ${function.name}` is declared twice in the same block")
		}
		var scope = functions.fold(place, Place::function)
		return list.map { child ->
			node(child, scope).also { node ->
				if (node !is ValNode) return@also
				val type = node.type?.let { className(it.code) } ?: CONSTRUCTOR_CALL.find(node.value.code)?.groupValues?.get(1)
				scope = scope.value(node.name, node.type?.code, type)
			}
		}
	}

	private fun node(source: Node, place: Place): Node {
		val node = when {
			source is ElementNode && callsVariable(source, place) -> variable(source, place)
			source is RenderNode && source.args == null -> bareName(source, place)
			else -> source
		}
		place.parent?.let { checkChild(node, it) }
		val inside = place.copy(top = false)
		when (node) {
			is ElementNode -> return element(node, place)
			is ComponentNode -> {
				val attributes = node.attributes.map { attribute ->
					if (attribute !is ExprAttr) return@map attribute
					val target = bindingTarget(attribute.expr.code, place) ?: return@map attribute
					BindAttr(attribute.name, Kotlin(target, attribute.expr.span), attribute.span)
				}
				component(node.copy(attributes = attributes))
				val content = inside.copy(parent = null)
				val fills = node.fills.map { it.copy(children = nodes(it.children, content.declaring(identifiers(it.params?.code.orEmpty())))) }
				return node.copy(attributes = attributes, children = nodes(node.children, content), fills = fills)
			}
			is ForNode -> {
				val header = LOOP_HEADER.find(node.header.code)
				if (header == null) diagnostics.error(node.header.span, "a `@for` header is `item in items`")
				val (pattern, type) = header?.destructured?.toList() ?: listOf("", "")
				val items = identifiers(pattern)
				val loop = inside.declaring(items, type.takeIf { items.size == 1 }?.let { className(it.substringAfter(':')) })
				return node.copy(children = nodes(node.children, loop), empty = nodes(node.empty, inside))
			}
			is IfNode -> return node.copy(
				branches = node.branches.map { branch ->
					val declared = branch.condition?.let { VAL_BINDING.find(it.code)?.groupValues?.get(1) }
					branch.copy(children = nodes(branch.children, if (declared == null) inside else inside.declaring(listOf(declared))))
				},
			)
			is FunNode -> {
				if (node.name in BLOCK_NAMES) diagnostics.error(node.span, "local markup can't be called `${node.name}` because `@${node.name}` is a block, rename it")
				/** It renders wherever it is called, so only the names come from around it. */
				var body = inside.copy(ancestors = emptyList(), parent = null).function(node.name)
				for (param in node.params) body = body.value(param.name, param.type.code, className(param.type.code))
				return node.copy(children = nodes(node.children, body))
			}
			is WhenNode -> {
				val declared = node.subject?.let { VAL_BINDING.find(it.code)?.groupValues?.get(1) }
				val branches = if (declared == null) inside else inside.declaring(listOf(declared))
				return node.withChildren { nodes(it, branches) }
			}
			is GlobalNode -> {
				if (!place.top) diagnostics.error(node.span, "`<lithe:${node.target}>` goes at the top level of the markup, outside every element and block")
				return global(node, place)
			}
			is HeadNode -> {
				if (place.top) headContent(node.children)
				else diagnostics.error(node.span, "`<head>` goes at the top level of the markup, outside every element and block, put a condition inside it")
				return node
			}
			is RenderNode -> if (node.name !in propNames && node.name !in place.functions) {
				diagnostics.error(node.span, "`@${node.name}(...)` renders a prop or a `@fun`, and none is named `${node.name}` here")
			}
			is HtmlNode -> diagnostics.error(node.span, "`@html` must be the only child of an element because it replaces the whole content of that element")
			is AwaitNode -> {
				val declared = VAL_BINDING.find(node.header.code)?.groupValues?.get(1)
				return node.copy(
					children = nodes(node.children, if (declared == null) inside else inside.declaring(listOf(declared))),
					pending = node.pending?.let { nodes(it, inside) },
					catch = node.catch?.let { it.copy(children = nodes(it.children, inside.declaring(listOf(it.name)))) },
				)
			}
			is TextNode, is ExprNode, is CommentNode, is IfNode, is KeyNode, is ValNode, is VariableNode -> Unit
		}
		return node.withChildren { nodes(it, inside) }
	}

	/** A `<lithe:...>` tag listens, and `<lithe:window>` also binds what the window knows. */
	private fun global(node: GlobalNode, place: Place): GlobalNode {
		val tag = "lithe:${node.target}"
		checkDuplicates(node.attributes)
		val bound = if (node.target == "window") WINDOW_BINDINGS else emptySet()
		val attributes = node.attributes.map { attribute ->
			if (attribute is EventAttr) return@map attribute.also {
				val name = it.event
				if ('-' !in name && !DomTypes.sendsToPage(name)) customEventWarning(it, DomTypes::sendsToPage)
			}
			if (attribute is ExprAttr && attribute.name in bound) {
				val target = bindingTarget(attribute.expr.code, place)
				if (target != null) return@map BindAttr(attribute.name, Kotlin(target, attribute.expr.span), attribute.span)
			}
			val bindings = if (bound.isEmpty()) "" else " and binds ${bound.joinToString { "`$it={::name}`" }}"
			diagnostics.error(attribute.span, "`<$tag>` only takes events$bindings")
			attribute
		}
		return node.copy(attributes = attributes)
	}

	private fun customEventWarning(event: EventAttr, sends: (String) -> Boolean) {
		val name = event.event
		val meant = name.lowercase().removePrefix("on").takeIf(sends)?.let { ", write `@$it`" }.orEmpty()
		diagnostics.warning(event.span, "`@$name` only runs for a custom event, because browsers send none called `$name`$meant")
	}

	/** `@name` without parentheses is text, unless it names markup, whose forgotten parentheses would otherwise show on the page. */
	private fun bareName(node: RenderNode, place: Place): Node {
		if (node.name !in markupProps && node.name !in place.functions) return TextNode("@${node.name}", node.span)
		diagnostics.error(node.span, "`@${node.name}` renders markup with parentheses, write `@${node.name}()`")
		return node
	}

	/** The names of HTML win over declarations, and where no component can render, or with `@raw`, a tag is an element too. */
	private fun callsVariable(element: ElementNode, place: Place) =
		element.tag in place.names && element.tag !in HTML_ELEMENTS && !element.rawText && place.ancestors.none { it in STATIC_ONLY }

	private fun variable(element: ElementNode, place: Place): VariableNode {
		val name = element.tag
		if (name !in place.markup) diagnostics.error(
			element.span,
			"`<$name>` can't render `$name` because only a `@fun` or a name declared with a `@Markup` type is rendered by a tag",
		)
		checkDuplicates(element.attributes)
		if (element.children.any { it !is CommentNode && !(it is TextNode && it.value.isBlank()) }) {
			diagnostics.error(element.span, "`<$name>` calls the variable `$name`, so it takes no content")
		}
		for (attribute in element.attributes) {
			if (attribute is SpreadAttr || attribute is ThisAttr) {
				val described = if (attribute is SpreadAttr) "`{*...}`" else "`${attribute.name}`"
				diagnostics.error(attribute.span, "$described isn't possible on `<$name>` because it calls a variable, which takes its attributes as arguments")
			}
		}
		return VariableNode(name, element.attributes, element.span)
	}

	/** The nodes the HTML parser moves out of [parent], or reads as plain text there. Blocks are transparent, their content is checked on its own. */
	private fun checkChild(node: Node, parent: String) {
		/** An `@await` writes comments around its content, which would be text there. */
		if (parent in TEXT_ONLY && (node is ElementNode || node is CommentNode || node is ComponentNode || node is VariableNode || node is AwaitNode)) {
			diagnostics.error(node.span, "`<$parent>` only holds text because the browser reads its content as text")
		}
		val allowed = TABLE_CHILDREN[parent] ?: return
		val isText = node is ExprNode || node is TextNode && node.value.isNotBlank()
		if (isText) diagnostics.error(node.span, "text can't sit directly in `<$parent>` because the browser moves it out of the table")
		if (node is ElementNode && node.tag !in allowed) {
			diagnostics.error(node.span, "`<${node.label}>` can't sit directly in `<$parent>` because the browser would build another tree than the one rendered")
		}
	}

	private fun element(written: ElementNode, place: Place): ElementNode {
		val element = written.copy(attributes = written.attributes.map { elementAttribute(it, place) })
		val tag = element.tag
		checkDuplicates(element.attributes)
		checkNesting(element, place)
		if (tag in NOT_RENDERED && place.ancestors.none { it in NOT_RENDERED } && !element.isStatic()) {
			diagnostics.error(element.span, "dynamic content inside `<$tag>` isn't possible because it is not part of the DOM tree")
		}
		checkBindings(element)
		if ((tag == "textarea" || tag == "select") && element.attributes.any { it.name == "value" && it !is BindAttr }) {
			val instead = if (tag == "textarea") "write it as the content or bind it with `value={::name}`" else "set `selected` on its option"
			diagnostics.error(element.span, "`<$tag>` has no `value` attribute, $instead")
		}
		for (event in element.attributes.filterIsInstance<EventAttr>()) {
			val name = event.event
			/** Custom elements and names with a `-` are how custom events are told, so only the rest can be a typo. */
			if ('-' !in tag && '-' !in name && !DomTypes.sends(name)) customEventWarning(event, DomTypes::sends)
		}
		if (tag == "img" && element.attributes.none { it.name == "alt" || it is SpreadAttr }) diagnostics.warning(
			element.span,
			"`<img>` without `alt` says nothing to screen readers and search engines, `alt=\"\"` marks a decorative image",
		)

		val children = if (tag == "table") insertTbody(element.children) else element.children
		val inner = place.copy(ancestors = place.ancestors + tag, parent = tag, top = false)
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
		val language = place.ancestors.lastOrNull { it in FOREIGN || it in HTML_HOSTS }
		if (language in FOREIGN && tag in FOREIGN_CLOSERS) error("`<$tag>` can't sit inside `<$language>` because the browser moves it out")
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
			val written = "`${bind.property}={...}`"
			if (event == null) diagnostics.error(bind.span, "binding $written isn't possible yet because only `value` and `checked` are bound")
			else if (!supported) {
				diagnostics.error(bind.span, "binding $written isn't possible here yet because only text inputs and `<textarea>` bind `value`, and checkboxes bind `checked`")
			} else if (element.attributes.any { it is EventAttr && it.event == event }) {
				diagnostics.error(bind.span, "a bound `${bind.property}` and `@$event` can't be on the same element because the binding already owns the `$event` listener")
			} else if (element.tag == "textarea" && element.children.any { !(it is TextNode && it.value.isBlank()) }) {
				diagnostics.error(bind.span, "a bound `value` can't be on a `<textarea>` with content because the binding already sets it")
			}
		}
	}

	private fun component(component: ComponentNode) {
		checkDuplicates(component.attributes)
		for (attribute in component.attributes) {
			val name = when (attribute) {
				is StaticAttr, is ExprAttr, is InterpolatedAttr, is ListAttr -> attribute.name
				is EventAttr -> attribute.event
				is BindAttr -> attribute.property
				is SpreadAttr, is ThisAttr, is StyleAttr, is RawAttr -> {
					val described = if (attribute is SpreadAttr) "`{*...}`" else "`${attribute.name}`"
					diagnostics.error(attribute.span, "$described isn't possible on a component because a component is not an element")
					continue
				}
			}
			if (!IDENTIFIER.matches(name)) diagnostics.error(attribute.span, "`$name` isn't a valid prop name because a prop is a Kotlin identifier")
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
		/** A `@fun` stays in the table, where every block of the table can call it. */
		val (functions, rows) = children.subList(first, end).partition { it is FunNode }
		val tbody = ElementNode("tbody", emptyList(), rows, false, Span(rows.first().span.start, rows.last().span.end))
		return children.take(first) + functions + tbody + insertTbody(children.drop(end))
	}

	private fun startsRows(node: Node): Boolean = when (node) {
		is ElementNode -> node.tag == "tr"
		is IfNode -> node.branches.any { branch -> branch.children.any(::startsRows) }
		is ForNode -> node.children.any(::startsRows) || node.empty.any(::startsRows)
		is KeyNode -> node.children.any(::startsRows)
		is WhenNode -> node.branches.any { branch -> branch.children.any(::startsRows) }
		is AwaitNode -> listOfNotNull(node.children, node.pending, node.catch?.children).any { it.any(::startsRows) }
		else -> false
	}

	private companion object {
		val COMPONENT_NAME = Regex("[A-Z][A-Za-z0-9_]*")
		val RESERVED_NAMES = setOf("Text", "Element", "StaticHtml", "Comment", "RawElement", "Choose", "Each", "Key", "Await", "Head", "Ui", "Markup")
		/** The blocks a children prop could otherwise be named like. */
		val BLOCK_PROPS = setOf("key", "await", "pending", "catch")
		val UPPERCASE = Regex("[A-Z]")
		/** `::name` or `receiver::name`. */
		val REFERENCE = Regex("(?:([A-Za-z_]\\w*)\\s*)?::\\s*([A-Za-z_]\\w*)")
		/** A type that names one class: `Form`, `ui.Form?`, `Form<Int>`. */
		val CLASS_NAME = Regex("(?:[A-Za-z_]\\w*\\.)*([A-Z]\\w*)(?:<.*>)?\\??")
		val CONSTRUCTOR_CALL = Regex("^(?:[a-z]\\w*\\.)*([A-Z]\\w*)\\s*(?:<[^()]*>)?\\(")
		/** A script declaration with its class: `val form: Form` or `val form = Form()`. */
		val TYPED_DECLARATION = Regex(
			"(?:(?:private|internal)\\s+)?(?:val|var)\\s+([A-Za-z_]\\w*)\\s*" +
				"(?::\\s*((?:[A-Za-z_]\\w*\\.)*[A-Z]\\w*)(?:<[^=]*>)?\\??\\s*(?:=|by\\b|$)|=\\s*(?:[a-z]\\w*\\.)*([A-Z]\\w*)\\s*(?:<[^()]*>)?\\()",
		)
		/** The `@` words of the markup, which `@fun` can't take. */
		val BLOCK_NAMES = setOf("key", "await", "pending", "catch", "html", "raw")
		val HEAD_ELEMENTS = setOf("title", "meta", "link", "script", "style")
		val META_KEYS = setOf("name", "property", "http-equiv")
		val HEAD_KEYS = META_KEYS + "rel"
		val NO_NESTING = setOf("a", "button", "form")
		/** Elements whose content is no part of the DOM tree. */
		val NOT_RENDERED = setOf("noscript", "template")
		val FOREIGN = setOf("svg", "math")
		/** The elements of SVG and MathML that hold HTML again. */
		val HTML_HOSTS = setOf("foreignObject", "desc", "title", "mi", "mn", "mo", "ms", "mtext")
		/** The HTML start tags the parser moves out of SVG and MathML. */
		val FOREIGN_CLOSERS = (
			"b big blockquote body br center code dd div dl dt em embed h1 h2 h3 h4 h5 h6 head hr i img li listing menu meta nobr ol p pre ruby s small " +
				"span strong strike sub sup table tt u ul var"
			).split(' ').toSet()
		/** Where a tag is always an element, since no component renders there. */
		val STATIC_ONLY = NOT_RENDERED + FOREIGN
		val ROW_SECTIONS = setOf("thead", "tbody", "tfoot", "caption", "colgroup")
		val WINDOW_BINDINGS = setOf("innerWidth", "innerHeight", "scrollX", "scrollY")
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

/** `val name = ` at the start of the condition of an `@if` or of the subject of an `@when`. */
internal val VAL_BINDING = Regex("^\\s*val\\s+([A-Za-z_]\\w*)\\s*(:[^=]*?)?\\s*=(?!=)\\s*")

/** `item in`, `item: Type in` or `(a, b) in`, the rest of the header is the items. */
internal val LOOP_HEADER = Regex("^\\s*(\\([^)]*\\)|[A-Za-z_]\\w*)(\\s*:[^)]*?)?\\s+in\\s+")

/** The callback a `prop var` generates next to its value, `value` gives `onValueChange`. */
internal fun changeCallback(prop: String) = "on${prop.replaceFirstChar { it.uppercase() }}Change"
