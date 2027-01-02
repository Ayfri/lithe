package io.github.ayfri.lithe.compiler

/**
 * Checks what the parser leaves open: props, fills, attributes, markup the browser would parse into another tree than the one rendered (see the
 * "HTML that parses back to the same tree" part of the hydration docs) and features the compiler does not emit yet. Rewrites the markup where the browser would.
 */
class Analyzer(
	private val source: LitheSource,
	diagnostics: Diagnostics,
	private var states: StateDeclarations = StateDeclarations(),
	private val components: Map<String, ComponentProps?> = emptyMap(),
) {
	/** Where the errors go: a `@fun` read again for one of its calls reports into a list of its own, see [checkCall]. */
	private var diagnostics = diagnostics

	/**
	 * Where a list of nodes ends up: [ancestors] are the enclosing element tags, [parent] is the element that receives the nodes, null at the root and in
	 * component content since only the component knows where it renders them. [names] are what the file declares, [markup] the ones a tag can render,
	 * [composables] the ones among them that hold a `@Composable`, [locals] the ones of the markup, [functions] the `@fun` among them, [types] the class
	 * of a name when it is written down, and [top] is true outside every element and block. [outside] is true in component content and in a `@fun`, which
	 * may render inside elements [ancestors] doesn't have, and [unread] under an `aria-hidden`.
	 */
	private data class Place(
		val ancestors: List<String> = emptyList(),
		val parent: String? = null,
		val names: Set<String> = emptySet(),
		val markup: Set<String> = emptySet(),
		val composables: Set<String> = emptySet(),
		val locals: Set<String> = emptySet(),
		val functions: Map<String, FunNode> = emptyMap(),
		val types: Map<String, String> = emptyMap(),
		val top: Boolean = false,
		val outside: Boolean = false,
		val unread: Boolean = false,
	) {
		/** [declared] shadow what had their names, and [type] is the class of a single one. */
		fun declaring(declared: Collection<String>, type: String? = null): Place {
			if (declared.isEmpty()) return this
			val shadowed = declared.toSet()
			val known = types - shadowed
			val types = if (type == null) known else known + (declared.single() to type)
			return copy(
				names = names + declared, markup = markup - shadowed, composables = composables - shadowed, locals = locals + declared,
				functions = functions - shadowed, types = types,
			)
		}

		/** A declaration of the markup, which a tag renders when its [type] is a `@Markup` or `@Composable` one. */
		fun value(name: String, type: String?, className: String?) = declaring(listOf(name), className).let {
			when {
				type == null -> it
				isComposableType(type) -> it.copy(markup = it.markup + name, composables = it.composables + name)
				isMarkupType(type) -> it.copy(markup = it.markup + name)
				else -> it
			}
		}

		fun function(node: FunNode) = declaring(listOf(node.name)).let { it.copy(markup = it.markup + node.name, functions = it.functions + (node.name to node)) }
	}

	private var propNames = emptySet<String>()
	private var markupProps = emptySet<String>()
	private var imports = emptyList<Import>()
	private var rest: RestProp? = null

	/** The statements of the script, set by [analyze]. */
	var script = emptyList<Statement>()
		private set

	fun analyze(file: LitheFile): LitheFile {
		checkComponentName()
		/** The parser reported what is wrong in the script, so this second reading stays silent. */
		val scanner = KotlinScanner(source.content, Diagnostics(source))
		checkProps(file.props)
		checkDefaults(file.props, scanner)
		imports = file.imports
		rest = file.props.firstOrNull { it.rest }?.let(::restProp)
		propNames = file.props.mapTo(HashSet()) { it.name }
		markupProps = file.props.filter { isMarkupType(it.type.code) }.mapTo(HashSet()) { it.name }
		script = file.script.flatMap(Statements(source.content, scanner)::split)
		states += stateDeclarations(source.content, scanner, script)
		val types = HashMap<String, String>()
		for (prop in file.props) className(prop.type.code)?.let { types[prop.name] = it }
		for (statement in script) TYPED_DECLARATION.matchAt(statement.declaration, 0)?.let { match ->
			val type = match.groups[2]?.value ?: match.groups[3]?.value
			if (type != null) types[match.groupValues[1]] = type.substringAfterLast('.')
		}
		val names = propNames + script.flatMap { it.declares } + file.imports.map { it.simpleName }
		val composables = file.props.filter { isComposableType(it.type.code) }.map { it.name } +
			script.filter { composableDeclaration(it) != null }.flatMap { it.declares }
		val markup = markupProps + script.filter(::declaresMarkup).flatMap { it.declares } + composables
		bindable = file.props.filter { it.mutable }.map { it.name }.toSet()
		val root = Place(names = names, markup = markup, composables = composables.toSet(), types = types, top = true)
		return file.copy(markup = nodes(file.markup, root))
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
		if (attribute !is ExprAttr) return attribute
		if (HANDLER_NAME.matches(attribute.name)) return EventAttr(attribute.name, null, attribute.expr, attribute.span).also {
			if (it.call == null) diagnostics.error(
				attribute.span,
				"`${attribute.name}={...}` takes a function, `::save` or `event -> save(event)`, write `${attribute.name} { ... }` to run code",
			)
		}
		if (!REFERENCE.matches(attribute.expr.code)) return attribute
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
			is TryNode -> diagnostics.error(node.span, "`@try` isn't possible in `<head>`, put the `<head>` in a component inside the `@try`")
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
		for (prop in props.filter { it.name in BLOCK_NAMES && isMarkupType(it.type.code) }) {
			diagnostics.error(prop.span, "a children prop can't be called `${prop.name}` because `@${prop.name}` is a block, rename it")
		}
		for (prop in props.filter { it.mutable }) {
			val callback = changeCallback(prop.name)
			props.firstOrNull { it.name == callback }?.let { diagnostics.error(it.span, "`$callback` is the change callback generated for `prop var ${prop.name}`") }
		}
		val rests = props.filter { it.rest }
		for (prop in rests.drop(1)) diagnostics.error(prop.span, "a component has one `*prop`, which receives every attribute no other prop takes")
		for (prop in rests) {
			if (prop.mutable) diagnostics.error(prop.span, "a `*prop` is a `val` because the parent builds what it holds")
			if (prop.default != null) diagnostics.error(prop.span, "a `*prop` takes no default because it is empty when the parent gives nothing")
			if (restProp(prop) == null) diagnostics.error(
				prop.type.span,
				"a `*prop` is typed with the element that takes the attributes, such as `Attributes<HTMLButtonElement>` or `Attributes<HTMLElement>`",
			)
		}
	}

	/**
	 * Props are declared one after the other, so a default that names itself or a later prop gets the parameter holding its accessor, which a template
	 * prints as it is. Named arguments and lambda parameters of the same name read nothing.
	 */
	private fun checkDefaults(props: List<Prop>, scanner: KotlinScanner) {
		for ((index, prop) in props.withIndex()) {
			val default = prop.default?.span ?: continue
			val later = props.drop(index).mapTo(HashSet()) { it.name }
			val bound = LAMBDA_HEADS.findAll(source.content.at(default)).flatMap { NAMES.findAll(it.value) }.mapTo(HashSet()) { it.value }
			val read = scanner.references(default).filterNot { ARGUMENT_NAME.matchesAt(source.content, it.end) }.map { source.content.at(it) }
				.firstOrNull { it in later && it !in bound } ?: continue
			diagnostics.error(prop.span, "the default of `${prop.name}` reads `$read`, which isn't set yet: a default reads the props declared before its own")
		}
	}

	/** A `@val` is visible to the nodes after it, a `@fun` to its whole list. */
	private fun nodes(list: List<Node>, place: Place): List<Node> {
		val functions = LinkedHashMap<String, FunNode>()
		for (function in list.filterIsInstance<FunNode>()) {
			if (functions.putIfAbsent(function.name, function) != null) {
				diagnostics.error(function.span, "`@fun ${function.name}` is declared twice in the same block")
			}
		}
		var scope = functions.values.fold(place, Place::function)
		return list.map { child ->
			node(child, scope).also { node ->
				if (node !is ValNode) return@also
				val type = node.type?.let { className(it.code) } ?: CONSTRUCTOR_CALL.find(node.value.code)?.groupValues?.get(1)
				scope = scope.value(node.name, node.type?.code, type)
			}
		}.also { Accessibility(diagnostics).headings(it, place.ancestors, place.unread) }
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
				val called = resolve(node.name)
				val target = called?.rest
				val (given, own) = if (called?.rest == null) emptyList<Attribute>() to node.attributes
				else node.attributes.partition { goesToRest(it, called) }
				/** The `style` and the handlers an element receives read like those written on it. */
				val rest = given.map { if (it.name == "style" || HANDLER_NAME.matches(it.name)) elementAttribute(it, place) else it }
				val attributes = own.map { attribute ->
					if (attribute !is ExprAttr) return@map attribute
					val bound = bindingTarget(attribute.expr.code, place)
					if (bound != null) return@map BindAttr(attribute.name, Kotlin(bound, attribute.expr.span), attribute.span)
					/** `onSelect={::pick}` is `onSelect { pick(it) }` when it takes one value, so no function reference reaches the client. */
					val handler = EventAttr(attribute.name, null, attribute.expr, attribute.span)
					if (attribute.name in called?.listeners.orEmpty() && handler.call != null) handler else attribute
				}
				component(node.copy(attributes = attributes))
				if (target != null) restArguments(node, target, attributes, rest, place)
				val content = inside.copy(parent = null, outside = true)
				val fills = node.fills.map { it.copy(children = nodes(it.children, content.declaring(identifiers(it.params?.code.orEmpty())))) }
				val arguments = target?.takeIf { rest.isNotEmpty() }?.let { RestArguments(it, rest) }
				/** Named with its default when the tag gives no prop, see [ComponentNode.defaulted]. */
				val defaulted = called?.names?.let { names -> names.firstOrNull { it != KOBWEB_ATTRS } ?: names.first() }
				return node.copy(attributes = attributes, children = nodes(node.children, content), fills = fills, rest = arguments, defaulted = defaulted)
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
				var body = inside.copy(ancestors = emptyList(), parent = null, outside = true).function(node)
				for (param in node.params) body = body.value(param.name, param.type.code, className(param.type.code))
				return node.copy(children = nodes(node.children, body))
			}
			is WhenNode -> {
				val declared = node.subject?.let { VAL_BINDING.find(it.code)?.groupValues?.get(1) }
				val branches = if (declared == null) inside else inside.declaring(listOf(declared))
				return node.withChildren { nodes(it, branches) }
			}
			is HeadNode -> {
				if (place.top) headContent(node.children)
				else diagnostics.error(node.span, "`<head>` goes at the top level of the markup, outside every element and block, put a condition inside it")
				return node
			}
			is RenderNode -> {
				val function = place.functions[node.name]
				if (function != null && node.args != null) checkCall(function, node.span, place)
				else if (function == null && node.name !in propNames) {
					diagnostics.error(node.span, "`@${node.name}(...)` renders a prop or a `@fun`, and none is named `${node.name}` here")
				}
			}
			is VariableNode -> place.functions[node.name]?.let { checkCall(it, node.span, place) }
			is HtmlNode -> diagnostics.error(node.span, "`@html` must be the only child of an element because it replaces the whole content of that element")
			is AwaitNode -> {
				val declared = VAL_BINDING.find(node.header.code)?.groupValues?.get(1)
				return node.copy(
					children = nodes(node.children, if (declared == null) inside else inside.declaring(listOf(declared))),
					pending = node.pending?.let { nodes(it, inside) },
					catch = node.catch?.let { it.copy(children = nodes(it.children, inside.declaring(listOf(it.name)))) },
				)
			}
			is TryNode -> {
				return node.copy(
					children = nodes(node.children, inside),
					catch = node.catch?.let { it.copy(children = nodes(it.children, inside.declaring(listOfNotNull(it.error, it.retry)))) },
				)
			}
			is TextNode, is ExprNode, is CommentNode, is KeyNode, is ValNode -> Unit
		}
		return node.withChildren { nodes(it, inside) }
	}

	/** What the `@fun` read again for one of its calls has that the browser would move or close, null while the markup is read where it is written. */
	private var misplacedInCall: MutableList<String>? = null

	/** The `@fun` being read again, so one that calls itself is read once. */
	private val reading = HashSet<FunNode>()

	/** Markup the browser would move or close where it sits. */
	private fun misplaced(span: Span, message: String) {
		val found = misplacedInCall ?: return diagnostics.error(span, message)
		found += message
	}

	/**
	 * A `@fun` renders where it is called, so its markup is read again as the content of the place of each call, and what the browser would move or
	 * close there is reported at the call. Reading it without that place too tells apart what is wrong wherever it renders, which is reported where it
	 * is written.
	 */
	private fun checkCall(function: FunNode, span: Span, place: Place) {
		if (place.ancestors.isEmpty() || !reading.add(function)) return
		fun read(target: Place): List<String> {
			val outer = diagnostics
			val outerFound = misplacedInCall
			val found = ArrayList<String>()
			diagnostics = Diagnostics(source)
			misplacedInCall = found
			try {
				var body = target.copy(top = false)
				for (param in function.params) body = body.value(param.name, param.type.code, className(param.type.code))
				nodes(function.children, body)
			} finally {
				diagnostics = outer
				misplacedInCall = outerFound
			}
			return found
		}
		val anywhere = read(place.copy(ancestors = emptyList(), parent = null)).toSet()
		val here = read(place)
		reading -= function
		for (message in here.distinct()) if (message !in anywhere) misplaced(span, "in `@${function.name}`, $message")
	}

	private fun customEventWarning(event: EventAttr) {
		val name = event.event
		val meant = name.lowercase().takeIf(DomTypes::sends)?.let { ", write `on$it`" }.orEmpty()
		diagnostics.warning(event.span, "`on$name` only runs for a custom event, because browsers send none called `$name`$meant", DiagnosticCode.UnknownEvent)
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
			"`<$name>` can't render `$name` because only a `@fun` or a name declared with a `@Markup` or `@Composable` type is rendered by a tag",
		)
		val composable = name in place.composables
		if (composable && (place.parent in TABLE_CHILDREN || "p" in place.ancestors)) diagnostics.error(
			element.span,
			"`<$name>` composes into a `<div>`, which can't sit inside `<p>` or directly in a table part",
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
		return VariableNode(name, element.attributes, element.span, composable)
	}

	/** The nodes the HTML parser moves out of [parent], or reads as plain text there. Blocks are transparent, their content is checked on its own. */
	private fun checkChild(node: Node, parent: String) {
		/** An `@await` writes comments around its content, which would be text there. */
		if (parent in TEXT_ONLY && (node is ElementNode || node is CommentNode || node is ComponentNode || node is VariableNode || node is AwaitNode)) {
			misplaced(node.span, "`<$parent>` only holds text because the browser reads its content as text")
		}
		val allowed = TABLE_CHILDREN[parent] ?: return
		val isText = node is ExprNode || node is TextNode && node.value.isNotBlank()
		if (isText) misplaced(node.span, "text can't sit directly in `<$parent>` because the browser moves it out of the table")
		if (node is ElementNode && node.tag !in allowed) {
			misplaced(node.span, "`<${node.label}>` can't sit directly in `<$parent>` because the browser would build another tree than the one rendered")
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
		checkRestSpread(element, place)
		if ((tag == "textarea" || tag == "select") && element.attributes.any { it.name == "value" && it !is BindAttr }) {
			val instead = if (tag == "textarea") "write it as the content or bind it with `value={::name}`" else "set `selected` on its option"
			diagnostics.error(element.span, "`<$tag>` has no `value` attribute, $instead")
		}
		for (event in element.attributes.filterIsInstance<EventAttr>()) {
			val name = event.event
			/** Custom elements and names with a `-` are how custom events are told, so only the rest can be a typo. */
			if ('-' !in tag && '-' !in name && !DomTypes.sends(name)) customEventWarning(event)
		}
		/** `pattern="\d{3}"` reads like a regex, but `{3}` is a Kotlin value, so the page would get `\d3`. */
		for (attribute in element.attributes.filterIsInstance<InterpolatedAttr>()) for (part in attribute.parts) {
			if (part !is ValuePart.Expr || !QUANTIFIER.matches(part.expr.code)) continue
			diagnostics.warning(
				part.expr.span,
				"`{${part.expr.code.trim()}}` is the Kotlin value `${part.expr.code.trim()}`, not text: write the whole value as a Kotlin string to keep its braces, " +
					"`${attribute.name}={\"\"\"...\"\"\"}`",
				DiagnosticCode.BracesInValue,
			)
		}
		if (tag == "img" && element.attributes.none { it.name == "alt" || it is SpreadAttr }) diagnostics.warning(
			element.span,
			"`<img>` without `alt` says nothing to screen readers and search engines, `alt=\"\"` marks a decorative image",
			DiagnosticCode.ImageWithoutAlt,
		)

		val children = if (tag != "table") element.children
		else insertTbody(element.children, place.functions + element.children.filterIsInstance<FunNode>().associateBy { it.name })
		val inner = place.copy(ancestors = place.ancestors + tag, parent = tag, top = false, unread = place.unread || Accessibility.mayHide(element))
		val content = children.filterNot { it is TextNode && it.value.isBlank() }
		val html = content.singleOrNull() as? HtmlNode
		val checked = element.copy(children = if (html != null) listOf(html) else nodes(children, inner))
		Accessibility(diagnostics).element(checked, place.ancestors, place.outside, place.unread)
		return checked
	}

	private fun checkRestSpread(element: ElementNode, place: Place) {
		val prop = rest?.takeIf { it.tags.isNotEmpty() && it.name !in place.locals && element.dynamic == null && element.tag !in it.tags } ?: return
		for (spread in element.attributes.filterIsInstance<SpreadAttr>().filter { it.expr.code.trim() == prop.name }) {
			diagnostics.error(spread.span, "`{*${prop.name}}` holds the attributes of ${prop.described}, which `<${element.tag}>` doesn't take")
		}
	}

	private fun checkNesting(element: ElementNode, place: Place) {
		val tag = element.tag
		fun error(reason: String) = misplaced(element.span, "$reason, so the page would not match what was rendered")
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
		/** The parent is null where only the caller knows it, and empty for a dynamic tag, whose name only the page knows. */
		if (parents != null && !place.parent.isNullOrEmpty() && place.parent !in parents && place.parent !in TABLE_CHILDREN) {
			error("`<$tag>` must sit in ${parents.joinToString(" or ") { "`<$it>`" }} because the browser drops or moves it elsewhere")
		}
	}

	private fun checkBindings(element: ElementNode) {
		for (bind in element.attributes.filterIsInstance<BindAttr>()) {
			val type = (element.attributes.firstOrNull { it.name == "type" } as? StaticAttr)?.value?.lowercase()
			val written = "`${bind.property}={...}`"
			if (bind.property !in BOUND) diagnostics.error(bind.span, "binding $written isn't possible because only ${BOUND.joinToString { "`$it`" }} are bound")
			else if (!bindable(bind.property, element.tag, type)) {
				diagnostics.error(bind.span, "binding $written isn't possible on `<${element.tag}${type?.let { " type=\"$it\"" }.orEmpty()}>` because ${BOUND_ON.getValue(bind.property)}")
			} else if (bind.property == "group" && element.attributes.none { it.name == "value" && it !is BindAttr && it !is SpreadAttr }) {
				diagnostics.error(bind.span, "binding $written needs a `value` attribute, which is what the group holds when this one is checked")
			} else if (element.tag == "textarea" && element.children.any { !(it is TextNode && it.value.isBlank()) }) {
				diagnostics.error(bind.span, "a bound `value` can't be on a `<textarea>` with content because the binding already sets it")
			}
		}
	}

	/** The component a tag [name] calls, when it has props. */
	private fun resolve(name: String): ComponentProps? =
		if (components.isEmpty()) null else resolveComponent(name, imports, source.packageName, components.keys)?.let(components::get)

	/** Spreads, references and raw content stay component attributes, which are errors whether the component has a rest prop or not. */
	private fun goesToRest(attribute: Attribute, target: ComponentProps): Boolean = when (attribute) {
		is StaticAttr, is ExprAttr, is InterpolatedAttr, is ListAttr, is EventAttr -> propName(attribute) !in target.names
		is StyleAttr -> true
		is BindAttr, is SpreadAttr, is ThisAttr, is RawAttr -> false
	}

	private fun restArguments(node: ComponentNode, prop: RestProp, own: List<Attribute>, rest: List<Attribute>, place: Place) {
		checkDuplicates(rest)
		own.firstOrNull { propName(it) == prop.name }?.takeIf { rest.isNotEmpty() }?.let {
			diagnostics.error(it.span, "`${prop.name}` is given by name, so `<${node.name}>` takes no other attribute for it")
		}
		for (attribute in rest) {
			if (attribute is EventAttr) {
				if ('-' !in attribute.event && !DomTypes.sends(attribute.event)) customEventWarning(attribute)
			} else if (!prop.takes(attribute.name)) diagnostics.error(
				attribute.span,
				"`<${node.name}>` has no prop `${attribute.name}`, and ${prop.described}, which takes its other attributes, has no attribute of that name",
			) else if (attribute is ExprAttr && bindingTarget(attribute.expr.code, place) != null) diagnostics.error(
				attribute.span,
				"`${attribute.name}` can't be bound because `<${node.name}>` has no prop of that name, and attributes of a `*prop` are only read",
			)
		}
	}

	private fun component(component: ComponentNode) {
		checkDuplicates(component.attributes)
		for (attribute in component.attributes) {
			val name = when (attribute) {
				is StaticAttr, is ExprAttr, is InterpolatedAttr, is ListAttr, is EventAttr, is BindAttr -> attribute.name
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
	private fun insertTbody(children: List<Node>, functions: Map<String, FunNode>): List<Node> {
		val first = children.indexOfFirst { startsRows(it, functions) }
		if (first < 0) return children
		val end = (first + 1 until children.size).firstOrNull { (children[it] as? ElementNode)?.tag in ROW_SECTIONS } ?: children.size
		/** A `@fun` stays in the table, where every block of the table can call it. */
		val (declared, rows) = children.subList(first, end).partition { it is FunNode }
		val tbody = ElementNode("tbody", emptyList(), rows, false, Span(rows.first().span.start, rows.last().span.end))
		return children.take(first) + declared + tbody + insertTbody(children.drop(end), functions)
	}

	/** Whether [node] puts a `<tr>` where it sits. A call of one of the [functions] does when its markup does, and one that calls itself is read once. */
	private fun startsRows(node: Node, functions: Map<String, FunNode>): Boolean {
		fun rows(nodes: List<Node>) = nodes.any { startsRows(it, functions) }
		fun calls(name: String) = functions[name]?.let { function -> function.children.any { startsRows(it, functions - name) } } == true
		return when (node) {
			is ElementNode -> node.tag == "tr" || node.tag !in HTML_ELEMENTS && calls(node.tag)
			is RenderNode -> node.args != null && calls(node.name)
			is IfNode -> node.branches.any { rows(it.children) }
			is ForNode -> rows(node.children) || rows(node.empty)
			is KeyNode -> rows(node.children)
			is WhenNode -> node.branches.any { rows(it.children) }
			is AwaitNode -> listOfNotNull(node.children, node.pending, node.catch?.children).any(::rows)
			is TryNode -> rows(node.children) || node.catch?.let { rows(it.children) } == true
			else -> false
		}
	}

	private companion object {
		val COMPONENT_NAME = Regex("[A-Z][A-Za-z0-9_]*")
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
		val HEAD_ELEMENTS = setOf("title", "meta", "link", "script", "style")
		val META_KEYS = setOf("name", "property", "http-equiv")
		/** The start of a lambda that names its parameters, then each name. */
		val LAMBDA_HEADS = Regex("\\{[^{}\"]*?->")
		val NAMES = Regex("[A-Za-z_]\\w*")
		/** What follows the name of a named argument. */
		val ARGUMENT_NAME = Regex("\\s*=(?!=)")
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
		/** What an element can bind, and where. A radio only hears `change` when it gets checked, so its `checked` isn't bound: the group is. */
		val BOUND_ON = mapOf(
			"value" to "only text inputs, `<textarea>` and `<select>` bind `value`",
			"valueAsNumber" to "only inputs of type number and range bind `valueAsNumber`",
			"checked" to "only checkboxes bind `checked`",
			"group" to "only radios and checkboxes bind `group`",
			"open" to "only `<details>` binds `open`",
		)
		val BOUND = BOUND_ON.keys.toList()
		val TEXT_ONLY = setOf("textarea", "title")
		val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")

		/** The braces of a regex quantifier, `{3}` or `{2,5}`, which in an attribute value hold Kotlin. */
		val QUANTIFIER = Regex("\\s*\\d+\\s*(?:,\\s*\\d*\\s*)?")

		/** A start tag closes the open elements of the first set, unless one of the second set sits in between. */
		val AUTO_CLOSED = mapOf(
			"li" to (setOf("li") to setOf("ul", "ol", "menu")),
			"dt" to (setOf("dt", "dd") to setOf("dl")),
			"dd" to (setOf("dt", "dd") to setOf("dl")),
			"option" to (setOf("option") to setOf("select", "datalist")),
			"optgroup" to (setOf("optgroup") to setOf("select")),
			"rt" to (setOf("rt", "rp") to setOf("ruby")),
			"rp" to (setOf("rt", "rp") to setOf("ruby")),
		)
		val REQUIRED_PARENTS = buildMap {
			for (part in ROW_SECTIONS) put(part, listOf("table", "template"))
			put("col", listOf("colgroup", "template"))
			put("tr", listOf("tbody", "thead", "tfoot", "table", "template"))
			put("td", listOf("tr", "template"))
			put("th", listOf("tr", "template"))
		}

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

/**
 * The names of the runtime that generated code imports, which a component can't take: an explicit import wins over a component of the same package, so
 * `<Try />` next to an `@try` would call the runtime's `Try`.
 */
internal val RESERVED_NAMES = setOf(
	"Text", "Element", "ClonedElement", "StaticHtml", "Comment", "RawElement", "Choose", "Each", "Key", "Await", "Head", "Try", "Island", "IslandSlot",
	"Attributes", "RestAttribute", "ServerPage", "Ui", "Markup",
)

/** The `@` words of the markup that aren't Kotlin keywords, which neither `@fun` nor a children prop can take. */
internal val BLOCK_NAMES = setOf("key", "await", "pending", "catch", "html", "raw")

/** `val name = ` at the start of the condition of an `@if` or of the subject of an `@when`. */
internal val VAL_BINDING = Regex("^\\s*val\\s+([A-Za-z_]\\w*)\\s*(:[^=]*?)?\\s*=(?!=)\\s*")

/** `item in`, `item: Type in` or `(a, b) in`, the rest of the header is the items. */
internal val LOOP_HEADER = Regex("^\\s*(\\([^)]*\\)|[A-Za-z_]\\w*)(\\s*:[^)]*?)?\\s+in\\s+")

/** The callback a `prop var` generates next to its value, `value` gives `onValueChange`. */
internal fun changeCallback(prop: String) = "on${prop.replaceFirstChar { it.uppercase() }}Change"

/** Whether a `<tag>` of input [type], when it is an input with a static one, binds [property]. */
internal fun bindable(property: String, tag: String, type: String?) = when (property) {
	"value" -> tag == "textarea" || tag == "select" || tag == "input" && type != "checkbox" && type != "radio" && type != "file"
	"valueAsNumber" -> tag == "input" && (type == "number" || type == "range")
	"checked" -> tag == "input" && type == "checkbox"
	"group" -> tag == "input" && (type == "radio" || type == "checkbox")
	"open" -> tag == "details"
	else -> false
}
