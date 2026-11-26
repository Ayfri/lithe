package io.github.ayfri.lithe.compiler

import java.util.Collections
import java.util.IdentityHashMap

/** [Js] runs in the browser and holds everything, [Jvm] renders pages at build time without the browser-only code. */
internal enum class Platform { Js, Jvm }

/**
 * Writes the Kotlin file of a component for one platform. The component runs once: everything that can change is a lambda, which the browser runs again
 * when the state it reads changes.
 */
internal class Emitter(
	private val platform: Platform,
	private val source: LitheSource,
	private val file: LitheFile,
	private val script: List<Statement>,
	private val statements: Statements,
	private val scanner: KotlinScanner,
	private val browser: BrowserCode,
	private val names: ReactiveNames,
	private val stylesheet: Stylesheet?,
	private val diagnostics: Diagnostics,
) {
	private val writer = KotlinWriter()
	private val imports = sortedSetOf("$RUNTIME.Ui")
	private val referenced = HashSet<String>()

	/** The names of the loops and lambdas around the code being written, they shadow the declarations of the script. */
	private var locals = emptySet<String>()

	/** The delegated names in scope, which `@if` redeclares with the type its condition checks. */
	private var delegated = names.delegated

	/** The outermost elements of the markup, which carry the custom properties of the style block. */
	private val roots: MutableSet<ElementNode> = Collections.newSetFromMap(IdentityHashMap())

	/** Inside `@head`, where every element is built on its own and no style applies. */
	private var inHead = false

	/** The lists of the `@for` blocks with an `@else`, numbered so that two of them can share a scope. */
	private var lists = 0

	fun emit(): String {
		if (stylesheet?.variables?.isNotEmpty() == true) findRoots(file.markup)
		if (platform == Platform.Jvm) stylesheet?.let(::styles)
		component()
		val body = writer.toString()
		for (name in RUNTIME_NAMES) if (name in referenced) imports += "$RUNTIME.$name"
		if (platform == Platform.Js) for (name in BROWSER_NAMES) if (name in referenced) imports += "$RUNTIME.$name"
		val kept = file.imports.filterNot { platform == Platform.Jvm && it in browser.browserImports }.map { it.code.code }
		val generated = imports.map { "import $it" }.filterNot { it in kept }
		return buildString {
			append("@file:Suppress($SUPPRESSED)\n\n")
			if (source.packageName.isNotEmpty()) append("package ").append(source.packageName.split('.').joinToString(".", transform = ::identifier)).append("\n\n")
			for (line in generated + kept) append(line).append('\n')
			append('\n').append(body)
		}
	}

	private fun styles(stylesheet: Stylesheet) {
		val css = stylesheet.segments.joinToString("") { segment ->
			when (segment) {
				is CssSegment.Literal -> escapeKotlin(segment.text)
				is CssSegment.Constant -> segment.value.items.joinToString(" ") { "\${${code(it)}}" }
			}
		}
		writer.line("const val ${stylesName(source)}: String = \"$css\"")
		writer.line()
	}

	private fun component() {
		writer.line("context(_: Ui)")
		val name = source.componentName
		if (file.props.isEmpty()) writer.block("fun $name() {") { body() }
		else {
			writer.block("fun $name(", ") {") {
				for (prop in file.props) parameters(prop)
			}
			writer.indented { body() }
			writer.line("}")
		}
	}

	/** Every prop is an accessor, so a parent passes `{ value }` and the component follows it. */
	private fun parameters(prop: Prop) {
		val name = identifier(prop.name)
		val type = propType(prop)
		if (prop.default == null) writer.line("$name: () -> $type,")
		else writer.line("$name: (() -> $type)? = null,")
		if (prop.mutable) writer.line("${changeCallback(prop.name)}: (() -> ($type) -> Unit)? = null,")
	}

	private fun propType(prop: Prop) = markupType(code(prop.type))

	/** Delegates every prop to its accessor, so the script and the markup read it like a variable. */
	private fun declareProps() {
		for (prop in file.props) {
			val name = identifier(prop.name)
			val type = propType(prop)
			val accessor = prop.default?.let { "${use("prop")}($name) { ${code(it)} }" } ?: name
			use("getValue")
			if (prop.mutable) writer.line("var $name: $type by ${use("bindable")}($accessor, ${changeCallback(prop.name)})")
			else writer.line("val $name: $type by $accessor")
		}
	}

	private fun body() {
		declareProps()
		for (statement in script) {
			if (platform == Platform.Jvm && statement !in browser.kept) continue
			code(statement.code)
			writer.line(scriptLine(statement))
		}
		val (heads, markup) = file.markup.partition { it is HeadNode }
		/** Before the markup, so a block runs before the ones of the components it contains, which then win over it. */
		for (head in heads) head(head as HeadNode)
		nodes(markup)
	}

	private fun head(node: HeadNode) {
		inHead = true
		writer.block("${use("Head")} {") { nodes(node.children) }
		inHead = false
	}

	private fun scriptLine(statement: Statement): String {
		if (platform == Platform.Jvm) return statement.code.code
		val effect = statement.calls("effect")
		if (!effect && !statement.calls("mount")) return statement.code.code
		val separated = statements.separateCleanup(statement)
		return if (effect) lazyKeys(statement, separated) else separated
	}

	/** The keys of `effect(a, b) { }` are read again on every change, so they go in a lambda: `effect({ listOf<Any?>(a, b) }) { }`. */
	private fun lazyKeys(statement: Statement, code: String): String {
		val match = EFFECT.find(code) ?: return code
		val open = match.range.last
		if (code[open] == '{') return code.substring(0, open) + "({ emptyList() }) " + code.substring(open)
		val absolute = statement.code.span.start + open
		val close = open + scanner.closing(absolute) - absolute
		return code.substring(0, open) + "({ listOf<Any?>(${code.substring(open + 1, close)}) })" + code.substring(close + 1)
	}

	private fun findRoots(nodes: List<Node>) {
		for (node in nodes) {
			if (node is HeadNode) continue
			if (node !is ElementNode) node.withChildren { it.also(::findRoots) }
			else if (node.tag !in UNRENDERED) roots += node
		}
	}

	/** The names a `@val` of the list declares go out of scope with it. */
	private fun nodes(list: List<Node>) = withLocals(emptyList()) {
		var index = 0
		while (index < list.size) {
			val node = list[index]
			if (node is TextNode || node is ExprNode) {
				val run = list.subList(index, list.size).takeWhile { it is TextNode || it is ExprNode }
				text(run)
				index += run.size
			} else {
				node(node)
				index++
			}
		}
	}

	/** Adjacent texts and expressions are one text node. */
	private fun text(run: List<Node>) {
		if (run.all { it is TextNode }) {
			writer.line("${use("Text")}(${literal(run.joinToString("") { (it as TextNode).value })})")
			return
		}
		val single = run.singleOrNull()
		val value = if (single is ExprNode) textOf(single.expr)
		else run.joinToString("", "\"", "\"") { if (it is TextNode) escapeKotlin(it.value) else "\${${textOf((it as ExprNode).expr)}}" }
		writer.line("${use("Text")} { $value }")
	}

	private fun node(node: Node) {
		when (node) {
			is ElementNode -> element(node)
			is ComponentNode -> component(node)
			is CommentNode -> writer.line("${use("Comment")}(${literal(node.text)})")
			is IfNode -> conditional(node)
			is ForNode -> loop(node)
			is KeyNode -> key(node)
			is ValNode -> declare(node)
			is VariableNode -> variable(node)
			is RenderNode -> render(node)
			is TextNode, is ExprNode, is HtmlNode, is AwaitNode, is HeadNode -> error("handled before: $node")
		}
	}

	/** `Choose` picks the branch, and only a change of branch rebuilds the content. */
	private fun conditional(node: IfNode) {
		val conditions = node.branches.mapNotNull { it.condition }
		val narrowings = node.branches.indices.map { index ->
			val before = conditions.take(index).flatMap { Narrowing.whenFalse(it.code, delegated) }
			before + node.branches[index].condition?.let { Narrowing.whenTrue(it.code, delegated) }.orEmpty()
		}
		/** The conditions run on local copies, which Kotlin can smart cast from one check to the next. */
		val copies = narrowings.flatten().map { it.name }.distinct()
		val select = node.branches.indices.joinToString(" else ") { index ->
			node.branches[index].condition?.let { "if (${code(it)}) $index" } ?: "$index"
		} + if (node.branches.last().condition != null) " else -1" else ""
		writer.line("${use("Choose")}({")
		writer.indented {
			for (name in copies) writer.line("val ${identifier(name)} = ${identifier(name)}")
			writer.line(select)
		}
		val single = node.branches.size == 1
		writer.line(if (single) "}) {" else "}) { __branch ->")
		writer.indented {
			if (single) branch(node.branches.single(), narrowings.single())
			else writer.block("when (__branch) {") {
				for ((index, branch) in node.branches.withIndex()) writer.block("$index -> {") { branch(branch, narrowings[index]) }
			}
		}
		writer.line("}")
	}

	private fun branch(branch: Branch, narrowings: List<Narrowing>) {
		val used = scanner.references(branch.span).mapTo(HashSet()) { source.content.substring(it.start, it.end) }
		for (narrowing in narrowings.filter { it.name in used }.distinctBy { it.name }) {
			writer.line("val ${identifier(narrowing.name)} by ${use("derived")} { ${narrowing.value} }")
		}
		nodes(branch.children)
	}

	private fun loop(node: ForNode) {
		val match = checkNotNull(LOOP_HEADER.find(node.header.code)) { "a `@for` header is `item in items`" }
		val (pattern, type) = match.destructured
		val start = node.header.span.start + match.range.last + 1
		val items = Kotlin(node.header.code.substring(match.range.last + 1), Span(start, node.header.span.end))
		val itemsCode = "${use("loopItems")}(${code(items)})"
		val loopNames = IDENTIFIER.findAll(pattern).map { it.value }.filterNot { it == "_" }.toList()
		fun rows(list: String) = withLocals(loopNames) {
			val key = node.key?.let { ", { $pattern$type -> ${code(it)} }" }.orEmpty()
			val destructured = pattern.startsWith('(')
			val parameter = if (destructured) "__item" else "__${loopNames.firstOrNull() ?: "item"}"
			writer.line("${use("Each")}({ $list }$key) { $parameter ->")
			writer.indented {
				if (destructured) destructure(pattern, parameter)
				else if (loopNames.isNotEmpty()) {
					use("getValue")
					writer.line("val $pattern$type by $parameter")
				}
				nodes(node.children)
			}
			writer.line("}")
		}
		if (node.empty.isEmpty()) return rows(itemsCode)

		val list = "__list${lists++}"
		/** The test and the rows share the list. Static rendering reads it once, since a derived value would run the expression at each read. */
		if (platform == Platform.Jvm) writer.line("val $list = $itemsCode")
		else {
			use("getValue")
			writer.line("val $list by ${use("derived")} { $itemsCode }")
		}
		writer.block("${use("Choose")}({ if ($list.isEmpty()) 1 else 0 }) { __branch ->") {
			writer.block("if (__branch == 0) {", "} else {") { rows(list) }
			writer.indented { nodes(node.empty) }
			writer.line("}")
		}
	}

	private fun key(node: KeyNode) {
		val value = code(node.value)
		/** Parentheses keep an expression of several lines whole inside the lambda. */
		val wrapped = if ('\n' in value.trimEnd()) "($value)" else value
		writer.block("${use("Key")}({ $wrapped }) {") { nodes(node.children) }
	}

	/** Visible to the rest of its list, [nodes] restores the names around it. */
	private fun declare(node: ValNode) {
		val type = node.type?.let { ": ${code(it)}" }.orEmpty()
		val value = code(node.value)
		use("getValue")
		writer.line("val ${identifier(node.name)}$type by ${use("derived")} { $value }")
		locals = locals + node.name
		delegated = delegated + node.name
	}

	/** A delegated name can hold another function later, which `Key` then calls in place of the last one. */
	private fun variable(node: VariableNode) {
		val start = node.span.start + 1
		/** The tag name is code like any other, so static rendering checks it too. */
		val name = identifier(code(Kotlin(node.name, Span(start, start + node.name.length))))
		fun call() = if (node.attributes.isEmpty()) writer.line("$name()")
		else writer.block("$name(", ")") { for (attribute in node.attributes) argument(attribute, named = false) }
		if (node.name in delegated) writer.block("${use("Key")}({ $name }) {") { call() } else call()
	}

	/** Declares the names of a `(a, b)` pattern, each one reads its component of what [accessor] returns. */
	private fun destructure(pattern: String, accessor: String) {
		use("getValue")
		splitCommas(pattern.removeSurrounding("(", ")")).forEachIndexed { index, name ->
			if (name.trim() != "_") writer.line("val ${name.trim()} by { $accessor().component${index + 1}() }")
		}
	}

	/** Markup receives accessors: `@row(user)` is `row({ user })`. */
	private fun render(node: RenderNode) {
		referenced += node.name
		val nullable = file.props.first { it.name == node.name }.type.code.trimEnd().endsWith('?')
		val call = identifier(node.name) + if (nullable) "?.invoke" else ""
		val args = node.args?.let { arguments ->
			code(arguments)
			scanner.splitTopLevel(arguments.span, ',').filter { it.start < it.end }.joinToString { span ->
				val argument = source.content.substring(span.start, span.end)
				val named = NAMED_ARGUMENT.find(argument)
				val value = argument.substring(named?.range?.last?.plus(1) ?: 0).trim()
				/** A trailing line comment would swallow the closing brace. */
				"${named?.value?.trim()?.plus(" ").orEmpty()}{ $value${if ("//" in value) "\n" else ""} }"
			}
		}
		writer.line("$call(${args.orEmpty()})")
	}

	private fun element(element: ElementNode) {
		if (!inHead && element.isStatic() && element !in roots) {
			writer.line("${use("StaticHtml")}(${literal(scoped(element).toHtml())})")
			return
		}
		val tag = literal(element.tag)
		val attributes = attributeLines(element)
		val html = element.children.singleOrNull() as? HtmlNode
		val raw = element.rawText && element.tag in RAW_TEXT_ELEMENTS
		val name = use(if (html != null || raw) "RawElement" else "Element")
		val rawContent = when {
			html != null -> textOf(html.expr)
			raw -> literal((element.children.singleOrNull() as TextNode?)?.value.orEmpty())
			else -> null
		}
		val bound = element.attributes.filterIsInstance<BindAttr>().firstOrNull { element.tag == "textarea" }
		val hasChildren = rawContent == null && (bound != null || element.children.isNotEmpty())
		val hooks = platform == Platform.Js && element.attributes.any { it is EventAttr || it is BindAttr || it is ThisAttr }
		val tail = when {
			rawContent != null -> " { $rawContent }"
			hasChildren -> " {"
			else -> ""
		}
		if (attributes.isEmpty() && !hooks) writer.line(if (tail.isEmpty()) "$name($tag)" else "$name($tag)$tail")
		else writer.block("$name($tag, {", "})$tail") {
			attributes.forEach(writer::line)
			if (hooks) listeners(element)
		}
		if (!hasChildren) return
		writer.indented { if (bound != null) writer.line("${use("Text")} { ${textOf(bound.target)} }") else nodes(element.children) }
		writer.line("}")
	}

	/** The element with the scope class on every element a scoped selector could match, for static HTML. */
	private fun scoped(element: ElementNode): ElementNode {
		val stylesheet = stylesheet ?: return element
		val children = element.children.map { if (it is ElementNode) scoped(it) else it }
		if (!stylesheet.scopes(element)) return element.copy(children = children)
		val existing = element.attributes.firstOrNull { it.name == "class" } as StaticAttr?
		val value = listOfNotNull(existing?.value?.takeIf { it.isNotEmpty() }, stylesheet.scope).joinToString(" ")
		val scope = StaticAttr("class", value, element.span)
		val attributes = if (existing == null) element.attributes + scope else element.attributes.map { if (it === existing) scope else it }
		return element.copy(attributes = attributes, children = children)
	}

	/** The attribute calls of an element, in source order: a constant one is written once, a [dynamic] one follows the state it reads. */
	private fun attributeLines(element: ElementNode): List<String> {
		val scope = stylesheet?.takeIf { !inHead && it.scopes(element) }?.scope
		val spread = element.attributes.any { it is SpreadAttr }
		val declarations = styleDeclarations(element)
		val lines = ArrayList<String>()
		fun write(name: String, value: String, dynamic: Boolean, converts: Boolean = false) {
			lines += when {
				spread -> "put(${literal(name)}, ${if (converts) "${use("attributeValue")}($value)" else value})"
				converts -> "${use("attrValue")}(${literal(name)}) { $value }"
				dynamic -> "attr(${literal(name)}) { $value }"
				else -> "attr(${literal(name)}, $value)"
			}
		}

		var classWritten = scope == null
		var styleWritten = declarations.isEmpty()
		for (attribute in element.attributes) {
			val name = attribute.name
			when {
				attribute is SpreadAttr -> lines += "putAll(${code(attribute.expr)})"
				attribute is BindAttr -> if (platform == Platform.Jvm && element.tag != "textarea") {
					write(attribute.property, code(attribute.target), dynamic = true, converts = true)
				}
				attribute !is StaticAttr && attribute !is ExprAttr && attribute !is InterpolatedAttr -> Unit
				name == "class" && !classWritten && !spread -> {
					classWritten = true
					if (attribute is StaticAttr) write(name, literal("${attribute.value.orEmpty()} $scope".trim()), dynamic = false)
					else write(name, "${use("spaced")}(${value(attribute)}, ${literal(scope!!)})", dynamic = true)
				}
				name == "style" && !styleWritten && !spread -> {
					styleWritten = true
					write(name, "${use("joinStyles")}(${(listOf(value(attribute)) + declarations).joinToString()})", dynamic = true)
				}
				attribute is ExprAttr && !(name.startsWith("aria-") || name.startsWith("data-")) -> write(name, code(attribute.expr), dynamic = true, converts = true)
				else -> write(name, value(attribute), dynamic = attribute !is StaticAttr)
			}
		}
		/** A spread map may set `class` and `style` too, so they are merged with what it holds. */
		if (!classWritten) write("class", if (spread) "${use("spaced")}(this[\"class\"], ${literal(scope!!)})" else literal(scope!!), dynamic = false)
		if (!styleWritten) {
			val styles = if (spread) listOf("this[\"style\"]") + declarations else declarations
			write("style", "${use("joinStyles")}(${styles.joinToString()})", dynamic = true)
		}
		if (!spread) return lines
		return listOf("attributes {", "\tbuildMap {") + lines.map { "\t\t$it" } + listOf("\t}", "}")
	}

	/** An attribute value as a `String?` expression. */
	private fun value(attribute: Attribute): String = when (attribute) {
		is StaticAttr -> literal(attribute.value.orEmpty())
		is ExprAttr -> "${use("textOrNull")}(${code(attribute.expr)})"
		is InterpolatedAttr -> interpolation(attribute.parts)
		else -> error("not an attribute with a value: $attribute")
	}

	private fun interpolation(parts: List<ValuePart>): String {
		val single = parts.singleOrNull()
		if (single is ValuePart.Variable) return textOf(Kotlin(single.name, single.span))
		if (single is ValuePart.ExprList && single.items.size == 1) return textOf(single.items.single())
		val template = parts.joinToString("", "\"", "\"") { part ->
			when (part) {
				is ValuePart.Literal -> escapeKotlin(part.text)
				is ValuePart.Expr -> "\${${textOf(part.expr)}}"
				is ValuePart.Variable -> "\${${textOf(Kotlin(part.name, part.span))}}"
				is ValuePart.ExprList -> "\${${spaced(part.items)}}"
			}
		}
		val lists = parts.any { it is ValuePart.Variable || it is ValuePart.ExprList }
		return if (lists) "${use("normalizeSpaces")}($template)" else template
	}

	/** The `styleEntry` calls of `@style` and of the custom properties of the style block. */
	private fun styleDeclarations(element: ElementNode): List<String> {
		val declarations = ArrayList<String>()
		for (attribute in element.attributes.filterIsInstance<StyleAttr>()) {
			for (entry in attribute.entries) {
				declarations += when (entry) {
					is StyleEntry.Shorthand -> "${use("styleEntry")}(${literal(entry.kebab)}, ${code(Kotlin(entry.ident, attribute.span))})"
					is StyleEntry.Expr -> "${use("styleEntry")}(${code(entry.expr)})"
				}
			}
		}
		if (element !in roots) return declarations
		return declarations + stylesheet!!.variables.map { variable ->
			val single = (variable.parts.singleOrNull() as? VariablePart.Value)?.value
			val value = if (single != null) variableValue(single) else variable.parts.joinToString("", "\"", "\"") { part ->
				when (part) {
					is VariablePart.Literal -> escapeKotlin(part.text)
					is VariablePart.Value -> "\${${if (part.value.items.size == 1) textOf(part.value.items.single()) else spaced(part.value.items)}}"
				}
			}
			"${use("styleEntry")}(${literal(variable.name)}, $value)"
		}
	}

	private fun variableValue(value: CssPiece.Value) = if (value.items.size == 1) code(value.items.single()) else spaced(value.items)

	/** Listeners come before bindings and element hooks, all after the attributes, so a bound input has its `type`, `min` and `max` first. */
	private fun listeners(element: ElementNode) {
		val type = DomTypes.element(element.tag)
		for (attribute in element.attributes.filterIsInstance<EventAttr>()) {
			val params = attribute.params?.code?.removeSurrounding("(", ")")?.trim()
			val body = code(attribute.body)
			if (params == null) writer.block("on(${literal(attribute.event)}) {") { writer.line(body) }
			else writer.block("${use("onEvent")}<${DomTypes.event(attribute.event)}>(${literal(attribute.event)}) { $params ->") {
				/** The cast gives `currentTarget` and, on form controls, `target` the type of the element. */
				if (IDENTIFIER.matches(params) && params != "_") writer.line("$params as web.events.HasTargets<$type, ${DomTypes.target(element.tag)}>")
				writer.line(body)
			}
		}
		for (attribute in element.attributes.filterIsInstance<BindAttr>()) {
			val function = use(if (attribute.property == "value") "bindValue" else "bindChecked")
			val target = code(attribute.target)
			writer.line("$function({ $target }) { $target = it }")
		}
		for (attribute in element.attributes.filterIsInstance<ThisAttr>()) {
			val params = attribute.params
			if (params == null) writer.line("${use("thisRef")}<$type> { ${code(attribute.body)} = it }")
			else {
				code(attribute.body)
				writer.block("${use("setup")}<$type> { ${params.code.removeSurrounding("(", ")")} ->") {
					writer.line(statements.separateCleanup(attribute.body, attribute.body.span))
				}
			}
		}
	}

	private fun component(component: ComponentNode) {
		val content = component.children.takeIf { children -> children.any { it !is CommentNode } }
		if (component.attributes.isEmpty() && component.fills.isEmpty() && content == null) {
			writer.line("${component.name}()")
			return
		}
		writer.block("${component.name}(", ")") {
			for (attribute in component.attributes) argument(attribute)
			for (fill in component.fills) {
				val pattern = fill.params?.code?.trim().orEmpty()
				val declared = IDENTIFIER.findAll(pattern).map { it.value }.filterNot { it == "_" }.toList()
				val destructured = pattern.startsWith('(')
				val parameters = if (destructured) listOf("__item") else declared.takeIf { pattern.isNotEmpty() }
					?.let { splitCommas(pattern).map { name -> name.trim().let { if (it == "_") it else "__$it" } } }.orEmpty()
				withLocals(declared) {
					val head = if (parameters.isEmpty()) "" else " ${parameters.joinToString()} ->"
					writer.block("${identifier(fill.name)} = { {$head", "} },") {
						if (destructured) destructure(pattern, "__item")
						else for (name in declared) {
							use("getValue")
							writer.line("val $name by __$name")
						}
						nodes(fill.children)
					}
				}
			}
			if (content != null) writer.block("children = { {", "} },") { nodes(content) }
		}
	}

	/** One argument of a call: [named] after its attribute for a component, passed by position to a variable. */
	private fun argument(attribute: Attribute, named: Boolean = true) {
		fun prefix(name: String) = if (named) "${identifier(name)} = " else ""
		when (attribute) {
			is StaticAttr -> writer.line("${prefix(attribute.name)}{ ${attribute.value?.let(::literal) ?: "true"} },")
			is ExprAttr -> writer.line("${prefix(attribute.name)}{ ${code(attribute.expr)} },")
			is InterpolatedAttr -> writer.line("${prefix(attribute.name)}{ ${interpolation(attribute.parts)} },")
			is EventAttr -> {
				val params = attribute.params?.code
				val head = "${prefix(attribute.event)}{ {${params?.let { " $it ->" }.orEmpty()}"
				withLocals(params?.let { IDENTIFIER.findAll(it).map { match -> match.value }.toList() }.orEmpty()) {
					/** A handler that needs the browser stays a prop of the static output, without its body. */
					if (platform == Platform.Jvm && browser.cause(attribute.body.span, locals) != null) writer.line("$head} },")
					else writer.block(head, "} },") { writer.line(code(attribute.body)) }
				}
			}
			is BindAttr -> {
				val target = code(attribute.target)
				writer.line("${identifier(attribute.property)} = { $target },")
				writer.line("${changeCallback(attribute.property)} = { { $target = it } },")
			}
			is SpreadAttr, is ThisAttr, is StyleAttr, is RawAttr -> error("rejected by the analyzer: $attribute")
		}
	}

	private fun textOf(expr: Kotlin) = "${use("textOf")}(${code(expr)})"

	private fun spaced(items: List<Kotlin>) = "${use("spaced")}(${items.joinToString { code(it) }})"

	/** The code of a fragment as it goes into the output, and the check that static rendering can run it. */
	private fun code(fragment: Kotlin): String {
		for (reference in scanner.references(fragment.span)) referenced += source.content.substring(reference.start, reference.end)
		if (platform == Platform.Jvm) browser.cause(fragment.span, locals)?.let { cause ->
			diagnostics.error(
				fragment.span,
				"this isn't possible during static rendering because it needs the browser API `$cause`, use it in `mount`, `effect` or an event handler",
			)
		}
		/** A trailing line comment would swallow what follows the fragment. */
		return if ("//" in fragment.code) fragment.code + "\n" else fragment.code
	}

	/** Imports a runtime function and gives its name. */
	private fun use(name: String): String {
		imports += "$RUNTIME.$name"
		return name
	}

	private inline fun withLocals(declared: List<String>, body: () -> Unit) {
		val outerLocals = locals
		val outerDelegated = delegated
		locals = outerLocals + declared
		delegated = outerDelegated + declared
		body()
		locals = outerLocals
		delegated = outerDelegated
	}

	private companion object {
		const val RUNTIME = "io.github.ayfri.lithe"
		const val SUPPRESSED = "\"USELESS_CAST\", \"UNCHECKED_CAST\", \"UNCHECKED_CAST_TO_EXTERNAL_INTERFACE\", \"UNUSED_VARIABLE\", \"NAME_SHADOWING\""

		/** Elements that render nothing, so they never need the custom properties of the style block. */
		val UNRENDERED = setOf("base", "link", "meta", "noscript", "script", "style", "template")

		/** The runtime names a component can write in its own Kotlin. */
		val RUNTIME_NAMES = listOf("state", "derived", "ref", "on")
		val BROWSER_NAMES = listOf("mount", "effect")
		val IDENTIFIER = Regex("[A-Za-z_]\\w*")
		val NAMED_ARGUMENT = Regex("^\\s*[A-Za-z_]\\w*\\s*=(?!=)")

		/** The call of an effect statement, up to its `(` or `{`. */
		val EFFECT = Regex("\\beffect\\s*[({]")
	}
}

/** The constant of the JVM output that holds the stylesheet of a component. */
internal fun stylesName(source: LitheSource) = "${source.componentName}Styles"
