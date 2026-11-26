package io.github.ayfri.lithe.compiler

import java.util.Collections
import java.util.IdentityHashMap

/** [Js] runs in the browser and holds everything, [Jvm] renders pages at build time without the browser-only code. */
internal enum class Platform { Js, Jvm }

/** Writes the Kotlin file of a component for one platform. */
internal class Emitter(
	private val platform: Platform,
	private val source: LitheSource,
	private val file: LitheFile,
	private val script: List<Statement>,
	private val statements: Statements,
	private val scanner: KotlinScanner,
	private val browser: BrowserCode,
	private val stylesheet: Stylesheet?,
	private val diagnostics: Diagnostics,
) {
	private val writer = KotlinWriter()
	private val imports = sortedSetOf("androidx.compose.runtime.Composable")
	private val referenced = HashSet<String>()

	/** The names of the loops and lambdas around the code being written, they shadow the declarations of the script. */
	private var locals = emptySet<String>()

	/** The outermost elements of the markup, which carry the custom properties of the style block. */
	private val roots: MutableSet<ElementNode> = Collections.newSetFromMap(IdentityHashMap())

	fun emit(): String {
		if (stylesheet?.variables?.isNotEmpty() == true) findRoots(file.markup)
		if (platform == Platform.Jvm) stylesheet?.let(::styles)
		component()
		val body = writer.toString()
		for (name in RUNTIME_NAMES) if (name in referenced) imports += "$RUNTIME.$name"
		if (platform == Platform.Js) for (name in BROWSER_NAMES) if (name in referenced) imports += "$RUNTIME.$name"
		if ("by" in referenced) imports += listOf("androidx.compose.runtime.getValue", "androidx.compose.runtime.setValue")
		val kept = file.imports.filterNot { platform == Platform.Jvm && it in browser.browserImports }.map { it.code.code }
		val generated = imports.map { "import $it" }.filterNot { it in kept }
		return buildString {
			append("@file:Suppress(\"USELESS_CAST\", \"UNCHECKED_CAST\", \"UNCHECKED_CAST_TO_EXTERNAL_INTERFACE\", \"UNUSED_VARIABLE\")\n\n")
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
		val mutable = file.props.filter { it.mutable }
		if (mutable.isNotEmpty()) writer.line("@Suppress(\"NAME_SHADOWING\")")
		writer.line("@Composable")
		val name = source.componentName
		if (file.props.isEmpty()) writer.block("fun $name() {") { body(mutable) }
		else {
			writer.block("fun $name(", ") {") {
				for (prop in file.props) parameters(prop)
			}
			writer.indented { body(mutable) }
			writer.line("}")
		}
	}

	private fun parameters(prop: Prop) {
		val name = identifier(prop.name)
		val default = prop.default?.let { " = ${code(it)}" }.orEmpty()
		writer.line("$name: ${code(prop.type)}$default,")
		if (!prop.mutable) return
		val type = prop.type.code.let { if ("->" in it) "($it)" else it }
		writer.line("${changeCallback(prop.name)}: ($type) -> Unit = {},")
	}

	private fun body(mutable: List<Prop>) {
		for (prop in mutable) {
			val name = identifier(prop.name)
			use("bindable")
			referenced += "by"
			writer.line("var $name by bindable($name, ${changeCallback(prop.name)})")
		}
		for (statement in script) {
			if (platform == Platform.Jvm && statement !in browser.kept) continue
			code(statement.code)
			val cleanup = platform == Platform.Js && (statement.calls("mount") || statement.calls("effect"))
			writer.line(if (cleanup) statements.separateCleanup(statement) else statement.code.code)
		}
		nodes(file.markup)
	}

	private fun findRoots(nodes: List<Node>) {
		for (node in nodes) {
			if (node !is ElementNode) node.withChildren { it.also(::findRoots) }
			else if (node.tag !in UNRENDERED) roots += node
		}
	}

	private fun nodes(list: List<Node>) {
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
		val single = run.singleOrNull()
		val value = when {
			single is ExprNode -> textOf(single.expr)
			run.all { it is TextNode } -> literal(run.joinToString("") { (it as TextNode).value })
			else -> run.joinToString("", "\"", "\"") { if (it is TextNode) escapeKotlin(it.value) else "\${${textOf((it as ExprNode).expr)}}" }
		}
		writer.line("${use("Text")}($value)")
	}

	private fun node(node: Node) {
		when (node) {
			is ElementNode -> element(node)
			is ComponentNode -> component(node)
			is CommentNode -> writer.line("${use("Comment")}(${literal(node.text)})")
			is IfNode -> conditional(node)
			is ForNode -> loop(node)
			is RenderNode -> render(node)
			is TextNode, is ExprNode, is HtmlNode, is AwaitNode, is HeadNode -> error("handled before: $node")
		}
	}

	private fun conditional(node: IfNode) {
		for ((index, branch) in node.branches.withIndex()) {
			val head = branch.condition?.let { "if (${code(it)}) {" } ?: "{"
			writer.line(if (index == 0) head else "} else $head")
			writer.indented { nodes(branch.children) }
		}
		writer.line("}")
	}

	private fun loop(node: ForNode) {
		withLocals(LOOP_NAMES.find(node.header.code)?.groupValues?.get(1)) {
			writer.block("for (${code(node.header)}) {") {
				val key = node.key
				if (key == null) nodes(node.children)
				else {
					imports += "androidx.compose.runtime.key"
					writer.block("key(${code(key)}) {") { nodes(node.children) }
				}
			}
		}
	}

	private fun render(node: RenderNode) {
		referenced += node.name
		val nullable = file.props.first { it.name == node.name }.type.code.endsWith('?')
		val call = identifier(node.name) + if (nullable) "?.invoke" else ""
		writer.line("$call(${node.args?.let(::code).orEmpty()})")
	}

	private fun element(element: ElementNode) {
		if (element.isStatic() && element !in roots) {
			writer.line("${use("StaticHtml")}(${literal(scoped(element).toHtml())})")
			return
		}
		val tag = literal(element.tag)
		val attributes = attributeLines(element)
		val html = element.children.singleOrNull() as? HtmlNode
		val raw = element.rawText && element.tag in RAW_TEXT_ELEMENTS
		val name = use(if (html != null || raw) "RawElement" else "Element")
		val content = when {
			html != null -> textOf(html.expr)
			raw -> literal((element.children.singleOrNull() as TextNode?)?.value.orEmpty())
			else -> null
		}
		val bound = element.attributes.filterIsInstance<BindAttr>().firstOrNull { element.tag == "textarea" }
		val hasChildren = content == null && (bound != null || element.children.isNotEmpty())
		val tail = content?.let { ", $it)" } ?: if (hasChildren) ") {" else ") {}"
		val hooks = platform == Platform.Js && element.attributes.any { it is EventAttr || it is BindAttr || it is ThisAttr }
		if (attributes.isEmpty() && !hooks) writer.line("$name($tag, {}$tail")
		else writer.block("$name($tag, {", "}$tail") {
			attributes.forEach(writer::line)
			if (hooks) listeners(element)
		}
		if (!hasChildren) return
		writer.indented { if (bound != null) writer.line("${use("Text")}(${textOf(bound.target)})") else nodes(element.children) }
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

	/** The attribute calls of an element, in source order. */
	private fun attributeLines(element: ElementNode): List<String> {
		val scope = stylesheet?.takeIf { it.scopes(element) }?.scope
		val spread = element.attributes.any { it is SpreadAttr }
		val declarations = styleDeclarations(element)
		val lines = ArrayList<String>()
		fun write(name: String, value: String, converts: Boolean = false) {
			lines += when {
				spread -> "put(${literal(name)}, ${if (converts) "${use("attributeValue")}($value)" else value})"
				converts -> "${use("attrValue")}(${literal(name)}, $value)"
				else -> "${use("attr")}(${literal(name)}, $value)"
			}
		}

		var classWritten = scope == null
		var styleWritten = declarations.isEmpty()
		for (attribute in element.attributes) {
			val name = attribute.name
			when {
				attribute is SpreadAttr -> lines += "putAll(${code(attribute.expr)})"
				attribute is BindAttr -> if (platform == Platform.Jvm && element.tag != "textarea") {
					write(attribute.property, code(attribute.target), converts = true)
				}
				attribute !is StaticAttr && attribute !is ExprAttr && attribute !is InterpolatedAttr -> Unit
				name == "class" && !classWritten && !spread -> {
					classWritten = true
					write(name, if (attribute is StaticAttr) literal("${attribute.value.orEmpty()} $scope".trim()) else "${use("spaced")}(${value(attribute)}, ${literal(scope!!)})")
				}
				name == "style" && !styleWritten && !spread -> {
					styleWritten = true
					write(name, "${use("joinStyles")}(${(listOf(value(attribute)) + declarations).joinToString()})")
				}
				attribute is ExprAttr && !(name.startsWith("aria-") || name.startsWith("data-")) -> write(name, code(attribute.expr), converts = true)
				else -> write(name, value(attribute))
			}
		}
		/** A spread map may set `class` and `style` too, so they are merged with what it holds. */
		if (!classWritten) write("class", if (spread) "${use("spaced")}(this[\"class\"], ${literal(scope!!)})" else literal(scope!!))
		if (!styleWritten) {
			val styles = if (spread) listOf("this[\"style\"]") + declarations else declarations
			write("style", "${use("joinStyles")}(${styles.joinToString()})")
		}
		if (!spread) return lines
		return listOf("${use("attributes")}(buildMap {") + lines.map { "\t$it" } + "})"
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
			if (params == null) writer.block("${use("on")}(${literal(attribute.event)}) {") { writer.line(body) }
			else writer.block("${use("onEvent")}<${DomTypes.event(attribute.event)}>(${literal(attribute.event)}) { $params ->") {
				/** The cast gives `currentTarget` and, on form controls, `target` the type of the element. */
				if (IDENTIFIER.matches(params) && params != "_") writer.line("$params as web.events.HasTargets<$type, ${DomTypes.target(element.tag)}>")
				writer.line(body)
			}
		}
		for (attribute in element.attributes.filterIsInstance<BindAttr>()) {
			val function = use(if (attribute.property == "value") "bindValue" else "bindChecked")
			val target = code(attribute.target)
			writer.line("$function($target) { $target = it }")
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
				val params = fill.params?.code
				withLocals(params) {
					writer.block("${identifier(fill.name)} = {${params?.let { " $it ->" }.orEmpty()}", "},") { nodes(fill.children) }
				}
			}
			if (content != null) writer.block("children = {", "},") { nodes(content) }
		}
	}

	private fun argument(attribute: Attribute) {
		when (attribute) {
			is StaticAttr -> writer.line("${identifier(attribute.name)} = ${attribute.value?.let(::literal) ?: "true"},")
			is ExprAttr -> writer.line("${identifier(attribute.name)} = ${code(attribute.expr)},")
			is InterpolatedAttr -> writer.line("${identifier(attribute.name)} = ${interpolation(attribute.parts)},")
			is EventAttr -> {
				val params = attribute.params?.code
				val head = "${identifier(attribute.event)} = {${params?.let { " $it ->" }.orEmpty()}"
				withLocals(params) {
					/** A handler that needs the browser stays a prop of the static output, without its body. */
					if (platform == Platform.Jvm && browser.cause(attribute.body.span, locals) != null) writer.line("$head},")
					else writer.block(head, "},") { writer.line(code(attribute.body)) }
				}
			}
			is BindAttr -> {
				val target = code(attribute.target)
				writer.line("${identifier(attribute.property)} = $target,")
				writer.line("${changeCallback(attribute.property)} = { $target = it },")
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

	private inline fun withLocals(declaration: String?, body: () -> Unit) {
		val outer = locals
		if (declaration != null) locals = outer + IDENTIFIER.findAll(declaration).map { it.value }
		body()
		locals = outer
	}

	private companion object {
		const val RUNTIME = "io.github.ayfri.lithe"

		/** Elements that render nothing, so they never need the custom properties of the style block. */
		val UNRENDERED = setOf("base", "link", "meta", "noscript", "script", "style", "template")

		/** The runtime names a component can write in its own Kotlin. */
		val RUNTIME_NAMES = listOf("state", "ref", "on")
		val BROWSER_NAMES = listOf("mount", "effect")
		val IDENTIFIER = Regex("[A-Za-z_]\\w*")
		val LOOP_NAMES = Regex("^\\s*(\\([^)]*\\)|[A-Za-z_]\\w*)(?:\\s*:[^)]*?)?\\s+in\\s")
	}
}

/** The constant of the JVM output that holds the stylesheet of a component. */
internal fun stylesName(source: LitheSource) = "${source.componentName}Styles"
