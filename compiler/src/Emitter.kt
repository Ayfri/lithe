package io.github.ayfri.lithe.compiler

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
	private val scanner: KotlinScanner,
	private val browser: BrowserCode,
	private val names: ReactiveNames,
	private val stylesheet: Stylesheet?,
	private val diagnostics: Diagnostics,
	sourceMaps: Boolean,
	/** The name of the table the texts of the markup are read from, null to write them in the code. */
	private val literalTable: String?,
	/** The qualified name the server render marks the component with when it can be an island, see [ClientUse.candidate], null for any other. */
	private val island: String?,
	/** Whether the Kotlin of a server renders the component, see [CompileOptions.perRequest]. */
	private val perRequest: Boolean,
) {
	/** The texts of the markup the code reads from its table, in the order it numbers them. */
	val literals = ArrayList<String>()
	private val writer = KotlinWriter(sourceMaps)
	private val imports = sortedSetOf("$RUNTIME.Ui")
	private val referenced = HashSet<String>()

	/** The names of the loops and lambdas around the code being written, they shadow the declarations of the script. */
	private var locals = emptySet<String>()

	/** The delegated names in scope, which `@if` redeclares with the type its condition checks. */
	private var delegated = names.delegated

	/** The script `val`s that never change, so the markup that only reads them is written once. */
	private val constants = Constants.declared(script)

	/** The keys of the loops around the code being written, whose names aren't shadowed. */
	private var rows = emptyList<RowKey>()

	/** Set while the bindings of an element and texts are written, where a comparison with a row key goes through the selector of its loop. */
	private var selecting = false
	private var selectors = 0

	/** The outermost elements of the markup that carry custom properties of the style block, with the ones each carries. */
	private val roots = IdentityHashMap<ElementNode, List<CssVariable>>()

	/** Inside `<head>`, where every element is built on its own and no style applies. */
	private var inHead = false

	/** The lists of the `@for` blocks with an `@else` and the values of `val` conditions and subjects, numbered so that two can share a scope. */
	private var lists = 0
	private var ifs = 0
	private var whens = 0
	private var tags = 0

	/** The Kotlin file, with the marks of [mapped] when it has source maps. */
	fun emit(): String {
		if (stylesheet?.variables?.isNotEmpty() == true) findRoots(stylesheet.variables)
		if (platform == Platform.Jvm) stylesheet?.let(::styles)
		component()
		val body = writer.toString()
		val own = file.imports.filterNot { platform == Platform.Jvm && it in browser.browserImports }
		/** A name the file imports is the one it means: importing the one of the runtime too would make it ambiguous. */
		val taken = own.mapTo(HashSet()) { it.simpleName }
		val automatic = if (platform == Platform.Js) RUNTIME_NAMES + BROWSER_NAMES else RUNTIME_NAMES
		for (name in automatic) if (name in referenced && name !in taken) imports += "$RUNTIME.$name"
		/** The listeners and page values, `window.onkeydown { }`, are extensions: a star import brings them without telling their receivers apart. */
		if (platform == Platform.Js) imports += "$RUNTIME.dom.*"
		val kept = own.map { it.code }
		val written = kept.mapTo(HashSet()) { it.code }
		val generated = imports.map { "import $it" }.filterNot { it in written }
		return buildString {
			append("@file:Suppress($SUPPRESSED${file.kotlinSuppressed.joinToString("") { ", ${literal(it)}" }})\n")
			/** Kotlin marks `JsAny` and `JsString` experimental for Wasm, in JavaScript too, so `it.detail` would ask every component for an opt-in. */
			if (platform == Platform.Js) append("@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)\n")
			append('\n')
			if (source.packageName.isNotEmpty()) append("package ").append(source.packageName.split('.').joinToString(".", transform = ::identifier)).append("\n\n")
			for (line in generated + kept.map { writer.origin(it.span.start) + writer.copied(it.code, it.span.start) }) append(line).append('\n')
			append('\n').append(body)
		}
	}

	/** A development build reads the CSS from the table of the component too, so an edit of the style block alone compiles nothing. */
	private fun styles(stylesheet: Stylesheet) {
		val css = stylesheet.segments.joinToString("") { segment ->
			when (segment) {
				is CssSegment.Literal -> markupPart(segment.text)
				is CssSegment.Constant -> segment.value.items.joinToString(" ") { "\${${code(it)}}" }
			}
		}
		val name = stylesName(source)
		if (literalTable == null) writer.line("const val $name: String = \"$css\"")
		else writer.line("val $name: String get() = ${use("devLiterals")}(${literal(literalTable)}).let { $LITERALS -> \"$css\" }")
		writer.line()
	}

	private fun component() {
		writer.line("context(_: Ui)")
		val name = source.componentName
		if (file.props.isEmpty()) writer.block("fun $name() {") { framed() }
		else {
			writer.block("fun $name(", ") {") {
				for (prop in file.props) writer.from(prop.span.start) { parameters(prop) }
			}
			writer.indented { framed() }
			writer.line("}")
			if (platform == Platform.Jvm && perRequest) valued(name)
		}
	}

	/**
	 * The function the routes of a server call, which takes values: nothing changes once the page left. Its receiver is the one of `respondLithe { }`, which
	 * Kotlin looks at before the functions without one, and the call goes through a function without that receiver, which would find this one again. Null
	 * stands for the default of a prop, which only the component knows how to compute, and an island then leaves it out of the page.
	 */
	private fun valued(name: String) {
		val props = file.props.map { it to platformValue(it) }
		writer.line()
		writer.line("context(_: Ui)")
		writer.block("fun ${use("ServerPage")}.$name(", ") = ${name}OfValues(") {
			for ((prop, value) in props) writer.line("${identifier(prop.name)}: ${value.type}${value.default?.let { " = $it" }.orEmpty()},")
		}
		writer.indented { for ((_, value) in props) writer.line("${value.accessor},") }
		writer.line(")")
		writer.line()
		writer.line("context(_: Ui)")
		writer.block("private fun ${name}OfValues(", ") = $name(") { for (prop in file.props) accessor(prop, plainType(prop)) }
		writer.indented { for (prop in file.props) identifier(prop.name).let { writer.line("$it = $it,") } }
		writer.line(")")
	}

	/** A prop as a parameter that takes its value: [type], [default] and the [accessor] the component takes. */
	private class ValueParameter(val type: String, val default: String?, val accessor: String)

	private fun platformValue(prop: Prop): ValueParameter {
		val name = identifier(prop.name)
		val type = plainType(prop)
		if (prop.default == null && !prop.rest) return ValueParameter(type, null, "{ $name }")
		val default = prop.default?.code?.trim().takeUnless { isComposableType(prop.type.code) } ?: "null"
		val function = isFunctionType(type)
		return when {
			function || !type.endsWith('?') -> ValueParameter(if (function) "($type)?" else "$type?", "null", "$name?.let { { it } }")
			/** Null is a value of its own here, so the default has to be one too. */
			default != "null" -> ValueParameter(type, default, "{ $name }")
			else -> ValueParameter(type, "null", "$name?.let { { it } }")
		}
	}

	/**
	 * A component that can be an island marks its content for a server render, with the accessors its function takes: only a page with islands reads them.
	 * Its markup without parameters is marked too, see [declareProps], so the browser finds its HTML in the page.
	 */
	private fun framed() {
		if (platform != Platform.Jvm || island == null) return body()
		val props = file.props.joinToString { "${literal(it.name)} to ${identifier(it.name)}" }
		writer.block("${use("Island")}(${literal(island)}, mapOf($props)) {", "}") { body() }
	}

	/** Every prop is an accessor, so a parent passes `{ value }` and the component follows it. */
	private fun parameters(prop: Prop) {
		val type = propType(prop)
		accessor(prop, type)
		if (prop.mutable) writer.line("${changeCallback(prop.name)}: (() -> ($type) -> Unit)? = null,")
	}

	/** The type of [prop] without the marks of a source map. */
	private fun plainType(prop: Prop) = if (prop.rest) propType(prop) else platformType(prop.type.code).trim()

	private fun accessor(prop: Prop, type: String) {
		val name = identifier(prop.name)
		if (prop.default == null && !prop.rest) writer.line("$name: () -> $type,")
		else writer.line("$name: (() -> $type)? = null,")
	}

	/** The element type of a rest prop only exists in the browser, so static rendering writes `Nothing` for it. */
	private fun propType(prop: Prop): String {
		val rest = restProp(prop.takeIf { it.rest } ?: return platformType(code(prop.type))) ?: error("rejected by the analyzer: $prop")
		return "${use("Attributes")}<${if (platform == Platform.Js) rest.element else "Nothing"}>"
	}

	/** The name of the rest prop, unless a local of the markup shadows it. */
	private val restName by lazy { file.props.firstOrNull { it.rest }?.name }

	private fun Attribute.spreadsRest() = this is SpreadAttr && restName != null && restName !in locals && expr.code.trim() == restName

	/** A composable type is `Any?` in static rendering, which never composes and may not know what the type names. */
	private fun platformType(type: String) = if (platform == Platform.Jvm && isComposableType(type)) "Any?" else markupType(type)

	/**
	 * Delegates every prop to its accessor, so the script and the markup read it like a variable. In the frame of an island, see [framed], markup without
	 * parameters goes through `IslandSlot`.
	 */
	private fun declareProps() {
		for (prop in file.props) writer.from(prop.span.start) {
			val name = identifier(prop.name)
			val type = propType(prop)
			val default = if (prop.rest) "${use("Attributes")}()" else prop.default?.let { defaultValue(prop, it) }
			val given = if (platform == Platform.Jvm && island != null && isSlotProp(prop)) "${use("IslandSlot")}(${literal(prop.name)}, $name)" else name
			val accessor = default?.let { if (platform == Platform.Jvm) "${use("prop")}($given, lazy { $it })" else "${use("prop")}($given) { $it }" } ?: given
			use("getValue")
			if (prop.mutable) writer.line("var $name: $type by ${use("bindable")}($accessor, ${changeCallback(prop.name)})")
			else writer.line("val $name: $type by $accessor")
		}
	}

	private fun defaultValue(prop: Prop, default: Kotlin) =
		if (platform == Platform.Jvm && isComposableType(prop.type.code)) "null" else code(default)

	private fun body() {
		if (literalTable != null) writer.line("val $LITERALS = ${use("devLiterals")}(${literal(literalTable)})")
		declareProps()
		for (statement in script) {
			if (platform == Platform.Jvm && statement !in browser.kept) continue
			val start = statement.code.span.start
			val standIn = if (platform == Platform.Jvm) browser.standIns[statement] else null
			if (standIn != null) {
				for (function in STAND_IN_FUNCTIONS) if ("$function<" in standIn || "$function(" in standIn) use(function)
				writer.from(start) { writer.line(standIn) }
				continue
			}
			/** For its checks, the statement is written below. */
			code(statement.code)
			writer.from(start) { writer.line(writer.copied(scriptCode(statement).let { if (platform == Platform.Js) BrowserValues.guarded(it) else it }, start)) }
		}
		val (heads, markup) = file.markup.partition { it is HeadNode }
		/** Before the markup, so a block runs before the ones of the components it contains, which then win over it. */
		for (head in heads) writer.from(head.span.start) { head(head as HeadNode) }
		nodes(markup)
	}

	private fun head(node: HeadNode) {
		inHead = true
		writer.block("${use("Head")} {") { nodes(node.children) }
		inHead = false
	}

	/**
	 * Gives each outermost element the custom properties its content reads. A property goes to every one of them when what reads it can't be told from the
	 * markup: classes or ids set by code, or an element of a `@fun`, which renders away from where it is written.
	 */
	private fun findRoots(variables: List<CssVariable>) {
		val outermost = ArrayList<ElementNode>()
		val inFunctions = ArrayList<ElementNode>()
		fun collect(nodes: List<Node>, inElement: Boolean, inFunction: Boolean) {
			for (node in nodes) {
				if (node is HeadNode) continue
				if (node is ElementNode) {
					if (!inElement && node.tag !in UNRENDERED) outermost += node
					if (inFunction) inFunctions += node
				}
				node.withChildren { it.also { children -> collect(children, inElement || node is ElementNode, inFunction || node is FunNode) } }
			}
		}
		collect(file.markup, inElement = false, inFunction = false)

		val changesClasses by lazy { CLASS_CHANGE.containsMatchIn(source.content) }
		val changesIds by lazy { ID_CHANGE.containsMatchIn(source.content) }
		val targeted = variables.associateWith { variable ->
			variable.subjects?.takeUnless { subjects ->
				subjects.any { it.classes.isNotEmpty() && changesClasses || it.ids.isNotEmpty() && changesIds || inFunctions.any(it::matches) }
			}
		}
		fun holds(node: Node, subjects: List<SelectorTarget>): Boolean {
			if (node is ElementNode && subjects.any { it.matches(node) }) return true
			var found = false
			node.withChildren { children -> children.also { found = found || it.any { child -> holds(child, subjects) } } }
			return found
		}
		for (element in outermost) {
			val carried = variables.filter { variable -> targeted.getValue(variable)?.let { holds(element, it) } != false }
			if (carried.isNotEmpty()) roots[element] = carried
		}
	}

	/** The names a `@val` of the list declares go out of scope with it. */
	private fun nodes(written: List<Node>) = withLocals(emptyList()) {
		for (run in runs(hoisted(written))) {
			val node = run.first()
			writer.from(node.span.start) { if (node.isText()) text(run) else node(node) }
		}
	}

	private fun Node.isText() = this is TextNode || this is ExprNode

	/** Adjacent texts and expressions are one text node, so they come together, and every other node alone. */
	private fun runs(nodes: List<Node>): List<List<Node>> {
		val runs = ArrayList<MutableList<Node>>()
		for (node in nodes) {
			if (node.isText() && runs.lastOrNull()?.first()?.isText() == true) runs.last() += node else runs += mutableListOf(node)
		}
		return runs
	}

	/** Whether [name] is a constant of the script that no name of the markup shadows. */
	private fun isScriptConstant(name: String) = name in constants && name !in locals

	/** A text of the markup as an expression: a string literal, or the read of its entry in the table. */
	private fun markupText(text: String): String {
		if (literalTable == null) return literal(text)
		literals += text
		return "$LITERALS[${literals.lastIndex}]"
	}

	/** [markupText] inside a string template. */
	private fun markupPart(text: String) = if (literalTable == null) escapeKotlin(text) else "\${${markupText(text)}}"

	/** Adjacent texts and expressions are one text node. */
	private fun text(run: List<Node>) {
		if (run.all { it is TextNode }) {
			writer.line("${use("Text")}(${markupText(run.joinToString("") { (it as TextNode).value })})")
			return
		}
		val (value, constant) = textValue(run)
		writer.line(if (constant) "${use("Text")}($value)" else "${use("Text")} { $value }")
	}

	/** The code of the value of a run of texts and expressions, and whether it is written once. */
	private fun textValue(run: List<Node>): Pair<String, Boolean> {
		val single = run.singleOrNull()
		val value = binding {
			if (single is ExprNode) textOf(single.expr)
			else run.joinToString("", "\"", "\"") { if (it is TextNode) markupPart(it.value) else "\${${textOf((it as ExprNode).expr)}}" }
		}
		/**
		 * A row keeps its key, so a text that reads nothing else is written once, and hydration still repairs it. An attribute stays followed: that is
		 * what repairs one when the browser lists other rows than the server did.
		 */
		val constant = run.all { node ->
			node !is ExprNode || Constants.isConstant(
				rows.fold(node.expr.code) { code, (key) -> if (key.path in code) key.occurrences.replace(code, ROW_KEY) else code },
			) { it == ROW_KEY || isScriptConstant(it) }
		}
		return value to constant
	}

	/**
	 * Whether the browser builds the row [element] by cloning it, which saves the calls of the elements inside: a lone element gains nothing and would ship
	 * the template code. A head only takes elements without elements inside, so none of its rows is cloned.
	 */
	private fun cloned(element: ElementNode) = !element.isStatic() && element.children.any { it is ElementNode } && templatable(element)

	/** Plain HTML elements and texts: blocks and components keep their own nodes, and the parser reads raw text and foreign elements apart. */
	private fun templatable(element: ElementNode): Boolean = element.dynamic == null && element.tag !in UNTEMPLATED && !element.rawText &&
		element.attributes.none { it is SpreadAttr || it is RawAttr } &&
		element.children.all { it.isText() || it is CommentNode || it is ElementNode && templatable(it) }

	/** The attributes of [element] a template holds: the static ones no value is merged into, with the scope class. */
	private fun templateAttributes(element: ElementNode): List<StaticAttr> {
		val styled = element in roots || element.attributes.any { it is StyleAttr }
		val attributes = element.attributes.filterIsInstance<StaticAttr>().filterNot { it.name == "style" && styled }
		val scope = stylesheet?.takeIf { it.scopes(element) }?.scope ?: return attributes
		if (element.attributes.any { it.name == "class" && it !is StaticAttr }) return attributes
		val written = attributes.firstOrNull { it.name == "class" }?.value
		val value = listOfNotNull(written?.takeIf { it.isNotEmpty() }, scope).joinToString(" ")
		return attributes.filterNot { it.name == "class" } + StaticAttr("class", value, element.span)
	}

	/** [element] with what never changes in it: an expression leaves a line break, the text node the browser then writes into. */
	private fun template(element: ElementNode): ElementNode = element.copy(
		attributes = templateAttributes(element),
		children = runs(element.children).map { run ->
			val node = run.first()
			when {
				node is ElementNode -> template(node)
				node is CommentNode -> node
				else -> TextNode(if (run.all { it is TextNode }) run.joinToString("") { (it as TextNode).value } else "\n", node.span)
			}
		},
	)

	/** What the template of [element] doesn't hold, in the order its clone gets it. */
	private fun wire(element: ElementNode) {
		val baked = templateAttributes(element).mapTo(HashSet()) { it.name }
		val attributes = binding { attributeLines(element, baked) }
		val hooks = element.attributes.any { it is EventAttr || it is BindAttr || it is ThisAttr }
		if (attributes.isNotEmpty() || hooks) writer.block("bindings {") {
			attributes.forEach(writer::line)
			if (hooks) listeners(element)
		}
		for ((index, run) in runs(element.children).withIndex()) {
			val node = run.first()
			if (node is ElementNode) {
				if (!node.isStatic()) writer.from(node.span.start) { writer.block("childAt($index) {") { wire(node) } }
			} else if (node.isText() && run.any { it is ExprNode }) writer.from(node.span.start) {
				val (value, constant) = textValue(run)
				writer.line(if (constant) "textAt($index, $value)" else "textAt($index) { $value }")
			}
		}
	}

	private inline fun <T> binding(body: () -> T): T {
		selecting = platform == Platform.Js
		return body().also { selecting = false }
	}

	/**
	 * The code of [fragment] with each `name == key` of a loop around it written as a call of the selector of that name, which only runs the bindings of
	 * the rows whose answer changes. A comparison stays as written unless it is a whole operand, and so does code with a lambda, which could declare the
	 * names again.
	 */
	private fun select(fragment: Kotlin): String {
		val code = fragment.code
		if (rows.isEmpty() || "==" !in code || '{' in code) return code
		/** Where the code reads a name, so a comparison spelled in a string stays text. */
		val reads by lazy { scanner.references(fragment.span).mapTo(HashSet()) { it.start - fragment.span.start } }
		val calls = rows.filter { it.key.path in code }.flatMap { (key, names, hidden) ->
			key.comparison.findAll(code).mapNotNull { match ->
				val name = match.groups[1]?.value ?: match.groups[2]!!.value
				val before = code.substring(0, match.range.first).trimEnd()
				val after = code.substring(match.range.last + 1).trimStart()
				val whole = (before.isEmpty() || OPERAND_OPENINGS.any(before::endsWith)) && (after.isEmpty() || OPERAND_ENDS.any(after::startsWith))
				if (!whole || name !in names || name in hidden || match.range.first !in reads) return@mapNotNull null
				match.range to "${key.selectors.getOrPut(name) { "__selector${selectors++}" }}(${key.path})"
			}
		}
		/** From the end, so the earlier ranges keep their place. */
		return calls.sortedByDescending { it.first.first }.fold(code) { text, (range, call) -> text.replaceRange(range, call) }
	}

	/** The key of a loop, when it is a member of one of the names of the loop, `row.id`, which then never changes for a row. */
	private fun rowKey(node: ForNode, loopNames: List<String>): RowKey? {
		val path = node.key?.code?.trim()?.takeIf { MEMBER_PATH.matches(it) && it.substringBefore('.') in loopNames } ?: return null
		return RowKey(LoopKey(path), delegated, loopNames.toSet())
	}

	private fun node(node: Node) {
		when (node) {
			is ElementNode -> element(node)
			is ComponentNode -> component(node)
			is CommentNode -> writer.line("${use("Comment")}(${markupText(node.text)})")
			is IfNode -> conditional(node)
			is WhenNode -> choose(node)
			is ForNode -> loop(node)
			is KeyNode -> key(node)
			is AwaitNode -> await(node)
			is TryNode -> tryBlock(node)
			is ValNode -> declare(node)
			is VariableNode -> variable(node)
			is FunNode -> function(node)
			is RenderNode -> render(node)
			is TextNode, is ExprNode, is HtmlNode, is HeadNode -> error("handled before: $node")
		}
	}

	/** `Choose` picks the branch, and only a change of branch rebuilds the content. */
	private fun conditional(node: IfNode) {
		/** `val name = expr` conditions hold when the value isn't null, which the branch reads as `name`. */
		val bindings = node.branches.map { branch -> branch.condition?.let { condition -> VAL_BINDING.find(condition.code)?.let { condition to it } } }
		val conditions = node.branches.mapIndexed { index, branch -> branch.condition?.takeIf { bindings[index] == null } }
		val narrowings = node.branches.indices.map { index ->
			val before = conditions.take(index).filterNotNull().flatMap { Narrowing.whenFalse(it.code, delegated) }
			before + conditions[index]?.let { Narrowing.whenTrue(it.code, delegated) }.orEmpty()
		}
		val values = bindings.mapIndexed { index, binding ->
			binding ?: return@mapIndexed null
			val (condition, match) = binding
			val expr = condition.from(match.range.last + 1)
			val used = used(expr.span)
			val value = "__if${ifs++}"
			/** The value is computed outside the conditions, so it narrows again what the conditions before it checked. */
			shared(value, narrowings[index].filter { it.name in used }.distinctBy { it.name }, expr)
			val (name, type) = match.destructured
			Bound(name, type, value)
		}
		/** The conditions run on local copies, which Kotlin can smart cast from one check to the next. */
		val copies = narrowings.flatten().map { it.name }.distinct()
		val select = node.branches.indices.joinToString(" else ") { index ->
			val condition = values[index]?.let { "${it.value} != null" } ?: conditions[index]?.let(::code)
			condition?.let { "if ($it) $index" } ?: "$index"
		} + if (node.branches.last().condition != null) " else -1" else ""
		writer.line("${use("Choose")}({")
		writer.indented {
			for (name in copies) writer.line("val ${identifier(name)} = ${identifier(name)}")
			writer.line(select)
		}
		val single = node.branches.size == 1
		writer.line(if (single) "}) {" else "}) { __branch ->")
		writer.indented {
			if (single) branch(node.branches.single(), narrowings.single(), values.single())
			else writer.block("when (__branch) {") {
				for ((index, branch) in node.branches.withIndex()) writer.block("$index -> {") { branch(branch, narrowings[index], values[index]) }
			}
		}
		writer.line("}")
	}

	/** A value that the test of a block and its branches read, computed once: a `derived` on the JVM computes at each read, so it is `lazy` there. */
	private fun shared(name: String, narrowed: List<Narrowing>, expr: Kotlin) {
		val head = "val $name by ${sharedDelegate()} {"
		if (narrowed.isEmpty()) writer.line("$head ${whole(code(expr))} }")
		else writer.block(head) {
			for (narrowing in narrowed) writer.line("val ${identifier(narrowing.name)} = ${narrowing.value}")
			writer.line(whole(code(expr)))
		}
	}

	private fun sharedDelegate() = if (platform == Platform.Jvm) "lazy" else use("derived").also { use("getValue") }

	private fun branch(branch: Branch, narrowings: List<Narrowing>, bound: Bound?) = withLocals(listOfNotNull(bound?.name)) {
		val used = used(branch.children)
		for (narrowing in narrowings.filter { it.name in used && it.name != bound?.name }.distinctBy { it.name }) {
			writer.line("val ${identifier(narrowing.name)} by ${use("derived")} { ${narrowing.value} }")
		}
		if (bound != null && bound.name in used) writer.line("val ${identifier(bound.name)}${bound.type} by ${use("derived")} { ${bound.value}!! }")
		nodes(branch.children)
	}

	private fun used(span: Span) = scanner.references(span).mapTo(HashSet()) { source.content.at(it) }

	private fun used(nodes: List<Node>) = markupReads(nodes, source.content, scanner)

	/** A `Choose` over the index of the branch a Kotlin `when` picks. A branch redeclares the subject it uses with the type its condition checks. */
	private fun choose(node: WhenNode) {
		val subject = node.subject
		val declared = subject?.let { VAL_BINDING.find(it.code) }
		val name = declared?.groupValues?.get(1) ?: subject?.code?.takeIf { IDENTIFIER.matches(it) }
		/** What a declared subject holds, which the branches read again, so it is shared with them. */
		val value = declared?.let {
			"__when${whens++}".also { value -> shared(value, emptyList(), subject.from(it.range.last + 1)) }
		}
		val head = if (value == null) subject?.let(::code) else declared.value + value
		writer.line("${use("Choose")}({")
		writer.indented {
			/** A local copy of a delegated name, which Kotlin can smart cast in the guard of a branch. */
			if (declared == null && name != null && name in delegated) writer.line("val ${identifier(name)} = ${identifier(name)}")
			writer.block("when${head?.let { " ($it)" }.orEmpty()} {") {
				for ((index, branch) in node.branches.withIndex()) writer.line("${code(branch.condition)} -> $index")
				if (node.branches.none { it.condition.code == "else" }) writer.line("else -> -1")
			}
		}
		writer.line("}) { __branch ->")
		writer.indented {
			writer.block("when (__branch) {") {
				for ((index, branch) in node.branches.withIndex()) writer.block("$index -> {") {
					val type = IS_BRANCH.find(branch.condition.code)?.groupValues?.get(1)
					val notNull = node.branches.take(index).any { it.condition.code == "null" } && branch.condition.code != "null"
					withLocals(listOfNotNull(declared?.groupValues?.get(1))) {
						if (name != null && name in used(branch.children) && (declared != null || type != null || notNull)) {
							val read = value ?: name
							val narrowed = if (type != null) "$read as $type" else if (notNull) "$read!!" else read
							val declaredType = if (type == null) declared?.groupValues?.get(2).orEmpty() else ""
							use("getValue")
							writer.line("val ${identifier(name)}$declaredType by ${use("derived")} { $narrowed }")
						}
						nodes(branch.children)
					}
				}
			}
		}
		writer.line("}")
	}

	private fun loop(node: ForNode) {
		val match = checkNotNull(LOOP_HEADER.find(node.header.code)) { "a `@for` header is `item in items`" }
		val (pattern, type) = match.destructured
		val itemsCode = "${use("loopItems")}(${code(node.header.from(match.range.last + 1))})"
		val loopNames = identifiers(pattern)
		fun rows(list: String) = withLocals(loopNames) {
			val row = rowKey(node, loopNames)
			val start = writer.position
			val key = node.key?.let { ", { $pattern$type -> ${whole(code(it))} }" }.orEmpty()
			val destructured = pattern.startsWith('(')
			val parameter = if (destructured) "__item" else "__${loopNames.firstOrNull() ?: "item"}"
			writer.line("${use("Each")}({ $list }$key) { $parameter ->")
			val outer = rows
			if (row != null) rows = rows + row
			writer.indented {
				if (destructured) destructure(pattern, parameter)
				else if (loopNames.isNotEmpty()) {
					use("getValue")
					writer.line("val $pattern$type by $parameter")
				}
				val row = (node.children.singleOrNull() as? ElementNode)?.takeIf { platform == Platform.Js && cloned(it) }
				if (row == null) nodes(node.children)
				else writer.from(row.span.start) { writer.block("${use("ClonedElement")}(${markupText(template(row).toHtml())}) {") { wire(row) } }
			}
			rows = outer
			writer.line("}")
			/** Declared above the list, once the rows told which names they compare with their key. */
			val declared = row?.key?.selectors.orEmpty().map { (name, variable) -> "val $variable = ${use("keySelector")} { ${identifier(name)} }" }
			writer.insert(start, declared)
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

	private fun key(node: KeyNode) = writer.block("${use("Key")}({ ${whole(code(node.value))} }) {") { nodes(node.children) }

	/** Parentheses keep an expression of several lines whole inside a lambda. */
	private fun whole(code: String) = if ('\n' in code.trimEnd()) "($code)" else code

	private fun await(node: AwaitNode) {
		val binding = VAL_BINDING.find(node.header.code)
		val loader = node.header.from(binding?.let { it.range.last + 1 } ?: 0)
		writer.line("${use("Await")}(")
		writer.indented {
			writer.line("{ ${whole(code(loader))} },")
			node.pending?.let { pending -> writer.block("pending = {", "},") { nodes(pending) } }
			node.catch?.let { catch ->
				writer.block("catch = { __error ->", "},") {
					withLocals(listOf(catch.name)) {
						if (catch.name in used(catch.children)) declare(catch.name, "", "__error")
						nodes(catch.children)
					}
				}
			}
		}
		val (name, type) = binding?.destructured?.toList().orEmpty().let { it.getOrNull(0) to it.getOrNull(1).orEmpty() }
		writer.block(") { __value ->") {
			withLocals(listOfNotNull(name)) {
				if (name != null) declare(name, type, "__value")
				nodes(node.children)
			}
		}
	}

	/**
	 * The content, and what shows when it throws, with the error as an accessor and the function that tries again. The names the head doesn't give are
	 * left out, and without a `@catch` the runtime shows nothing.
	 */
	private fun tryBlock(node: TryNode) {
		writer.line("${use("Try")}(")
		writer.indented { writer.block("{", "},") { nodes(node.children) } }
		val catch = node.catch ?: return writer.line(")")
		writer.block(") { __error, __retry ->") {
			withLocals(listOfNotNull(catch.error, catch.retry)) {
				catch.error?.let { declare(it, "", "__error") }
				catch.retry?.let { writer.line("val ${identifier(it)} = __retry") }
				nodes(catch.children)
			}
		}
	}

	/** A delegate of an accessor the runtime gives. */
	private fun declare(name: String, type: String, accessor: String) {
		use("getValue")
		writer.line("val ${identifier(name)}$type by $accessor")
	}

	/** Visible to the rest of its list, [nodes] restores the names around it. */
	private fun declare(node: ValNode) {
		val type = node.type?.let { ": ${platformType(code(it))}" }.orEmpty()
		val value = if (platform == Platform.Jvm && node.type?.let { isComposableType(it.code) } == true) "null" else code(node.value)
		writer.line("val ${identifier(node.name)}$type by ${sharedDelegate()} { $value }")
		shadow(listOf(node.name))
		locals = locals + node.name
		delegated = delegated + node.name
	}

	/** A `@fun` renders from anywhere in its block and Kotlin only sees what is declared above, so each one goes as early as what it reads allows. */
	private fun hoisted(list: List<Node>): List<Node> {
		val functions = list.filterIsInstance<FunNode>()
		if (functions.isEmpty()) return list
		val result = list.filterTo(ArrayList()) { it !is FunNode }
		val placed = HashSet<String>()
		fun place(function: FunNode) {
			if (!placed.add(function.name)) return
			val called = functions.filter { it !== function && calls(function, it.name) }
			called.forEach(::place)
			val read = used(listOf(function))
			var index = result.indexOfLast { it in called || it is ValNode && it.span.start < function.span.start && it.name in read } + 1
			/** Functions that don't call each other keep the order they are written in. */
			while (index < result.size && result[index] is FunNode) index++
			result.add(index, function)
		}
		functions.forEach(::place)
		for ((index, function) in result.withIndex()) {
			if (function !is FunNode) continue
			val above = result.subList(0, index).firstOrNull { calls(it, function.name) } ?: continue
			val reason = if (above is FunNode) "`@fun ${above.name}` and `@fun ${function.name}` can't render each other because Kotlin local functions only see the ones above them"
			else "`@${function.name}` renders here, above a `@val` that `@fun ${function.name}` needs, move the `@val` up"
			diagnostics.error(above.span, reason)
		}
		return result
	}

	/** Whether [node] or its content renders the `@fun` called [name], or passes it as `::name`. */
	private fun calls(node: Node, name: String): Boolean {
		fun refers(fragment: Kotlin) = Regex("::\\s*$name\\b").containsMatchIn(fragment.code)
		fun passes(attributes: List<Attribute>) = attributes.any {
			when (it) {
				is ExprAttr -> refers(it.expr)
				is ListAttr -> it.items.any(::refers)
				else -> false
			}
		}
		val own = when (node) {
			is RenderNode -> node.name == name || node.args?.let(::refers) == true
			is VariableNode -> node.name == name || passes(node.attributes)
			is ElementNode -> passes(node.attributes)
			is ComponentNode -> passes(node.attributes) || node.rest?.let { passes(it.attributes) } == true
			else -> false
		}
		if (own) return true
		var inside = false
		node.withChildren { children -> children.also { inside = inside || it.any { child -> calls(child, name) } } }
		return inside
	}

	/** A local function whose parameters are accessors, like the ones of a children prop, so `::name` can fill one. */
	private fun function(node: FunNode) {
		/** Visible to itself and to the rest of its list. */
		shadow(listOf(node.name))
		locals = locals + node.name
		delegated = delegated - node.name
		val name = identifier(node.name)
		fun body() = withLocals(node.params.map { it.name }) {
			for (param in node.params) {
				use("getValue")
				writer.line("val ${identifier(param.name)}: ${platformType(param.type.code)} by ${identifier(param.name)}")
			}
			nodes(node.children)
		}
		if (node.params.isEmpty()) return writer.block("fun $name() {") { body() }
		writer.block("fun $name(", ") {") {
			for ((index, param) in node.params.withIndex()) {
				val composable = platform == Platform.Jvm && isComposableType(param.type.code)
				val default = param.default?.let { written ->
					if (composable) return@let " = { null }"
					/** A parameter is an accessor, so a default takes the values of the earlier ones it reads first. */
					val read = used(written.span)
					val values = node.params.take(index).filter { it.name in read }.joinToString("") { "val ${identifier(it.name)} = ${identifier(it.name)}(); " }
					" = { $values${whole(code(written))} }"
				}.orEmpty()
				writer.line("${identifier(param.name)}: () -> ${platformType(code(param.type))}$default,")
			}
		}
		writer.indented { body() }
		writer.line("}")
	}

	/** A delegated name can hold another function later, which `Key` then calls in place of the last one. */
	private fun variable(node: VariableNode) {
		if (node.composable) return composable(node)
		val start = node.span.start + 1
		/** The tag name is code like any other, so static rendering checks it too. */
		val name = code(Kotlin(identifier(node.name), Span(start, start + node.name.length)))
		fun call() = if (node.attributes.isEmpty()) writer.line("$name()")
		else writer.block("$name(", ")") { for (attribute in node.attributes) argument(attribute, named = false) }
		if (node.name in delegated) writer.block("${use("Key")}({ $name }) {") { call() } else call()
	}

	/**
	 * One composition in a host of its own, whose Compose states follow the composable and each argument, so a change recomposes it and what it remembers
	 * stays. Static rendering writes the empty host, since composables only run in the browser.
	 */
	private fun composable(node: VariableNode) {
		val host = "${use("Element")}(${literal("div")}"
		val style = "attr(${literal("style")}, ${literal("display:contents")})"
		if (platform == Platform.Jvm) return writer.block("$host, {", "})") { writer.line(style) }
		writer.block("$host, {", "})") {
			writer.line(style)
			writer.block("${use("setup")}<web.html.HTMLDivElement> { __host ->") {
				val start = node.span.start + 1
				val name = code(Kotlin(identifier(node.name), Span(start, start + node.name.length)))
				writer.line("val __composable = $COMPOSE.composeState { $name }")
				node.attributes.forEachIndexed { index, attribute ->
					writer.block("val __argument$index = $COMPOSE.composeState(", ")") { argument(attribute, named = false) }
				}
				val arguments = node.attributes.indices.joinToString { "__argument$it.value" }
				writer.line("$COMPOSE.composeInto(__host) { __composable.value($arguments) }")
			}
		}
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
		/** A `@fun` or another local of the same name hides the prop, and only a prop can be null. */
		val prop = file.props.firstOrNull { it.name == node.name }?.takeIf { it.name !in locals }
		val nullable = prop?.type?.code?.trimEnd()?.endsWith('?') == true
		val call = identifier(node.name) + if (nullable) "?.invoke" else ""
		val args = node.args?.let { arguments ->
			code(arguments)
			scanner.listItems(arguments.span).joinToString { span ->
				val argument = source.content.at(span)
				val named = NAMED_ARGUMENT.find(argument)
				val start = named?.range?.last?.plus(1) ?: 0
				val rest = argument.substring(start)
				val value = rest.trim()
				val copy = writer.copied(value, span.start + start + rest.length - rest.trimStart().length)
				val name = named?.value?.trim()?.let { writer.copied(it, span.start + argument.length - argument.trimStart().length) + " " }.orEmpty()
				/** A trailing line comment would swallow the closing brace. */
				"$name{ ${whole("$copy${if ("//" in value) "\n" else ""}")} }"
			}
		}
		writer.line("$call(${args.orEmpty()})")
	}

	private fun element(element: ElementNode) {
		/** The server marks the picked options as it builds them, see `HtmlUi`. The browser adopts them whole, as they are. */
		val picked = platform == Platform.Jvm && (element.tag == "option" || element.tag == "optgroup")
		if (!inHead && element.isStatic() && element !in roots && !picked) {
			writer.line("${use("StaticHtml")}(${markupText(scoped(element).toHtml())})")
			return
		}
		val dynamic = element.dynamic ?: return element(element, literal(element.tag))
		/** `Key` builds the element again when its name changes. */
		val name = "__tag${tags++}"
		writer.line("val $name by ${sharedDelegate()} { ${use("tagName")}(${code(dynamic)}) }")
		writer.block("${use("Key")}({ $name }) {") { element(element, name) }
	}

	/** An element that is built on its own, [tag] is the code of its name. */
	private fun element(element: ElementNode, tag: String) {
		val attributes = binding { attributeLines(element) }
		val html = element.children.singleOrNull() as? HtmlNode
		val raw = element.rawText && element.tag in RAW_TEXT_ELEMENTS
		val name = use(if (html != null || raw) "RawElement" else "Element")
		val rawContent = when {
			html != null -> textOf(html.expr)
			raw -> markupText((element.children.singleOrNull() as TextNode?)?.value.orEmpty())
			else -> null
		}
		/** A bound `<textarea>` shows its value as its content. */
		val bound = element.attributes.filterIsInstance<BindAttr>().firstOrNull().takeIf { element.tag == "textarea" }
		val hasChildren = rawContent == null && (bound != null || element.children.isNotEmpty())
		val hooks = platform == Platform.Js && element.attributes.any { it is EventAttr || it is BindAttr || it is ThisAttr || it.spreadsRest() }
		val tail = when {
			rawContent != null -> " { $rawContent }"
			hasChildren -> " {"
			else -> ""
		}
		if (attributes.isEmpty() && !hooks) writer.line("$name($tag)$tail")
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
	private fun attributeLines(element: ElementNode, baked: Set<String> = emptySet()): List<String> {
		val scope = stylesheet?.takeIf { !inHead && it.scopes(element) }?.scope
		val spread = element.attributes.any { it is SpreadAttr }
		val declarations = styleDeclarations(element)
		val lines = ArrayList<String>()
		fun write(written: String, value: String, dynamic: Boolean, converts: Boolean = false) {
			/** `setAttribute` gives `xlink:href` no namespace, which shows nothing on an element the browser creates. SVG reads `href`. */
			val name = if (written == "xlink:href") "href" else written
			lines += when {
				spread -> "put(${literal(name)}, ${if (converts) "${use("attributeValue")}($value)" else value})"
				converts && dynamic -> "${use("attrValue")}(${literal(name)}) { $value }"
				converts -> "attr(${literal(name)}, ${use("attributeValue")}($value))"
				dynamic -> "attr(${literal(name)}) { $value }"
				else -> "attr(${literal(name)}, $value)"
			}
		}

		var classWritten = scope == null || "class" in baked
		var styleWritten = declarations.isEmpty()
		/**
		 * The browser clamps the value of an input it creates to the `min`, `max` and `step` it has then, so `value` is written last. A spread keeps the order,
		 * where the later of two values wins, and the runtime writes its `value` last.
		 */
		val attributes = if (platform == Platform.Js && element.tag == "input" && !spread) element.attributes.sortedBy { it.name == "value" }
		else element.attributes
		for (attribute in attributes) {
			val name = attribute.name
			val dynamic = !Constants.isConstant(attribute, ::isScriptConstant)
			when {
				attribute is StaticAttr && name in baked -> Unit
				attribute is SpreadAttr -> lines += "putAll(${pairsOfMapOf(code(attribute.expr))})"
				attribute is BindAttr -> if (platform == Platform.Jvm) serverBinding(element, attribute)?.let { (property, value) ->
					write(property, value, dynamic = true, converts = true)
				}
				attribute !is StaticAttr && attribute !is ExprAttr && attribute !is InterpolatedAttr && attribute !is ListAttr -> Unit
				name == "class" && !classWritten && !spread -> {
					classWritten = true
					if (attribute is StaticAttr) write(name, markupText("${attribute.value.orEmpty()} $scope".trim()), dynamic = false)
					else write(name, "${use("spaced")}(${value(attribute)}, ${literal(scope!!)})", dynamic)
				}
				name == "style" && !styleWritten && !spread -> {
					styleWritten = true
					write(name, "${use("joinStyles")}(${(listOf(value(attribute)) + declarations).joinToString()})", dynamic = true)
				}
				attribute is ExprAttr && !isState(name) -> write(name, whole(code(attribute.expr)), dynamic, converts = true)
				else -> write(name, value(attribute), dynamic)
			}
		}
		/** A spread map may set `class` and `style` too, so they are merged with what it holds. */
		if (!classWritten) write("class", if (spread) "${use("spaced")}(this[\"class\"], ${literal(scope!!)})" else literal(scope!!), dynamic = false)
		if (!styleWritten) {
			val styles = if (spread) listOf("this[\"style\"]") + declarations else declarations
			write("style", "${use("joinStyles")}(${styles.joinToString()})", dynamic = true)
		}
		if (!spread) return lines
		return listOf("attributes {") + lines.map { "\t$it" } + "}"
	}

	/** An attribute value as a `String?` expression. */
	private fun value(attribute: Attribute): String = when (attribute) {
		is StaticAttr -> markupText(attribute.value.orEmpty())
		is ExprAttr -> "${use("textOrNull")}(${code(attribute.expr)})"
		is InterpolatedAttr -> interpolation(attribute.parts)
		is ListAttr -> spaced(attribute.items)
		else -> error("not an attribute with a value: $attribute")
	}

	private fun interpolation(parts: List<ValuePart>) = parts.joinToString("", "\"", "\"") { part ->
		when (part) {
			is ValuePart.Literal -> markupPart(part.text)
			is ValuePart.Expr -> "\${${textOf(part.expr)}}"
		}
	}

	/** The `styleEntry` calls of a `style={...}`. */
	private fun styleEntries(attribute: StyleAttr): List<String> = attribute.entries.map { entry ->
		when (entry) {
			is StyleEntry.Shorthand -> "${use("styleEntry")}(${literal(entry.kebab)}, ${code(Kotlin(entry.ident, attribute.span))})"
			is StyleEntry.Expr -> "${use("styleEntry")}(${code(entry.expr)})"
		}
	}

	/** The `styleEntry` calls of `style={...}` and of the custom properties of the style block. */
	private fun styleDeclarations(element: ElementNode): List<String> {
		val declarations = element.attributes.filterIsInstance<StyleAttr>().flatMap(::styleEntries)
		val carried = roots[element] ?: return declarations
		return declarations + carried.map { variable ->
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

	private fun inputType(element: ElementNode) = (element.attributes.firstOrNull { it.name == "type" } as? StaticAttr)?.value?.lowercase()

	/** The runtime function that binds [bind] on [element], which the analyzer checked. */
	private fun bindFunction(element: ElementNode, bind: BindAttr) = when (bind.property) {
		"value" -> when {
			element.tag != "select" -> "bindValue"
			element.attributes.any { it.name == "multiple" } -> "bindSelectMany"
			else -> "bindSelect"
		}
		"valueAsNumber" -> "bindNumber"
		"group" -> if (inputType(element) == "radio") "bindRadio" else "bindCheckboxes"
		"open" -> "bindOpen"
		else -> "bindChecked"
	}

	/**
	 * The attribute the server writes for [bind], as its name and its Kotlin value, null for none. A `<textarea>` shows its value as its content, and a
	 * `<select>` has no attribute for its value: it hands its value to the options it holds, which the render marks `selected`. A group writes `checked`
	 * for the radio or checkbox whose own value it holds.
	 */
	private fun serverBinding(element: ElementNode, bind: BindAttr): Pair<String, String>? {
		val target = code(bind.target)
		return when (bind.property) {
			"value" -> when {
				element.tag == "textarea" -> null
				/** The render marks the options that hold it, see `HtmlUi`: each value of a list is ended by a unit separator. */
				element.tag == "select" ->
					if (element.attributes.any { it.name == "multiple" }) SELECT_VALUES to "$target.joinToString(\"\") { it + \"\\u001f\" }" else SELECT_VALUE to target
				else -> "value" to target
			}
			"valueAsNumber" -> "value" to target
			"group" -> {
				val text = ownValue(element).let { own -> if (own is StaticAttr) markupText(own.value.orEmpty()) else dynamicText(own) }
				"checked" to if (inputType(element) == "radio") "$target == $text" else "$text in $target"
			}
			else -> bind.property to target
		}
	}

	/** The `value` of the radio or checkbox of a group, which the analyzer requires. */
	private fun ownValue(element: ElementNode) = element.attributes.first { it.name == "value" && it !is BindAttr }

	private fun dynamicText(value: Attribute) = when (value) {
		is ExprAttr -> textOf(value.expr)
		is InterpolatedAttr -> interpolation(value.parts)
		else -> error("rejected by the analyzer: $value")
	}

	/**
	 * Bindings come before listeners and element hooks, all after the attributes, so a bound input has its `type`, `min` and `max` first. A binding listens
	 * before an `oninput` of the same element, whose handler then reads the new value.
	 */
	private fun listeners(element: ElementNode) {
		val type = DomTypes.element(element.tag)
		for (attribute in element.attributes.filterIsInstance<BindAttr>()) {
			val function = use(bindFunction(element, attribute))
			val target = code(attribute.target)
			/** A value of its own that can change is read with the group, so the effect that checks the control runs again with it. */
			val own = if (attribute.property == "group") ownValue(element).takeIf { !Constants.isConstant(it, ::isScriptConstant) } else null
			val read = when (own) {
				null -> ""
				/** A call, since Kotlin warns about a string left unused. */
				is InterpolatedAttr -> "${use("textOf")}(${dynamicText(own)}); "
				else -> "${dynamicText(own)}; "
			}
			writer.line("$function({ $read$target }) ${assignment(attribute.target, target)}")
		}
		for (attribute in element.attributes.filterIsInstance<EventAttr>()) {
			val params = params(attribute)
			val property = DomTypes.hasProperty(attribute.event)
			if (params == null && property) writer.block("on(${literal(attribute.event)}) {") { writer.line(code(attribute.body)) }
			else listener(
				use(if (property) "onEvent" else "addListener"), DomTypes.event(attribute.event), attribute, params, type, DomTypes.target(element.tag),
			)
		}
		for (spread in element.attributes.filterIsInstance<SpreadAttr>().filter { it.spreadsRest() }) {
			writer.line("${spread.expr.code.trim()}.listen(this)")
		}
		for (attribute in element.attributes.filterIsInstance<ThisAttr>()) {
			val params = attribute.params
			if (params == null) code(attribute.body).let { target -> writer.line("${use("thisRef")}<$type>({ $target }) ${assignment(attribute.body, target)}") }
			else {
				val body = code(attribute.body)
				writer.block("${use("setup")}<$type> { ${params.code.removeSurrounding("(", ")")} ->") { writer.line(body) }
			}
		}
	}

	/** A lambda that writes into [target], whose value takes another name than `it` when [written] already reads a variable called so. */
	private fun assignment(written: Kotlin, target: String) =
		if ("it" in used(written.span)) "{ __bound -> $target = __bound }" else "{ $target = it }"

	/** The names a handler gives the event: a body that reads `it` reads the event, and a reference hands it to its function. */
	private fun params(attribute: EventAttr) =
		attribute.params?.code?.removeSurrounding("(", ")")?.trim() ?: "it".takeIf { attribute.call != null || it in used(attribute.body.span) }

	/** A call of the listener [function] for an [event] type, [current] and [target] are the types of what it is heard on and sent to. */
	private fun listener(function: String, event: String, attribute: EventAttr, params: String?, current: String, target: String) {
		val body = code(attribute.call ?: attribute.body)
		val head = "$function<$event>(${literal(attribute.event)}) {"
		writer.block(if (params == null) head else "$head $params ->") {
			/** The cast gives `currentTarget` and, on form controls, `target` the type of the element. */
			if (params != null && IDENTIFIER.matches(params) && params != "_") writer.line("$params as web.events.HasTargets<$current, $target>")
			writer.line(body)
		}
	}

	private fun component(component: ComponentNode) {
		val content = component.children.takeIf { nodes -> nodes.any { it !is CommentNode } }
		val name = writer.copied(component.name, component.span.start + 1)
		if (component.attributes.isEmpty() && component.rest == null && component.fills.isEmpty() && content == null) {
			writer.line("$name(${component.defaulted?.let { "${identifier(it)} = null" }.orEmpty()})")
			return
		}
		writer.block("$name(", ")") {
			for (attribute in component.attributes) argument(attribute)
			component.rest?.let(::restArgument)
			for (fill in component.fills) {
				val pattern = fill.params?.code?.trim().orEmpty()
				val declared = identifiers(pattern)
				val destructured = pattern.startsWith('(')
				val parameters = if (destructured) listOf("__item") else declared.takeIf { pattern.isNotEmpty() }
					?.let { splitCommas(pattern).map { name -> name.trim().let { if (it == "_") it else "__$it" } } }.orEmpty()
				withLocals(declared) {
					val head = if (parameters.isEmpty()) "" else " ${parameters.joinToString()} ->"
					writer.from(fill.span.start) {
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
			}
			if (content != null) writer.block("children = { {", "} },") { nodes(content) }
		}
	}

	/** An `Attributes` of the values, and in the browser the listeners the element that spreads it adds, typed like the ones of that element. */
	private fun restArgument(rest: RestArguments) {
		val values = rest.attributes.filterNot { it is EventAttr }
		val events = if (platform == Platform.Js) rest.attributes.filterIsInstance<EventAttr>() else emptyList()
		writer.block("${identifier(rest.prop.name)} = {", "},") {
			writer.block("${use("Attributes")}(", if (events.isEmpty()) ")" else ") {") {
				for (attribute in values) writer.from(attribute.span.start) {
					writer.line("${use("RestAttribute")}(${literal(attribute.name)}) { ${restValue(attribute)} },")
				}
			}
			if (events.isEmpty()) return@block
			writer.indented {
				for (event in events) writer.from(event.span.start) {
					val type = rest.prop.element
					val target = DomTypes.target(rest.prop.tags.firstOrNull().orEmpty())
					listener(use("addListener"), DomTypes.event(event.event), event, params(event), type, target)
				}
			}
			writer.line("}")
		}
	}

	private fun restValue(attribute: Attribute): String = when (attribute) {
		is StyleAttr -> "${use("joinStyles")}(${styleEntries(attribute).joinToString()})"
		is ExprAttr -> if (isState(attribute.name)) value(attribute) else "${use("attributeValue")}(${code(attribute.expr)})"
		else -> value(attribute)
	}

	/** Whether `false` is a value of [name] to write out, where it removes any other attribute. */
	private fun isState(name: String) = name.startsWith("aria-") || name.startsWith("data-") || name in ENUMERATED

	/** One argument of a call: [named] after its attribute for a component, passed by position to a variable. */
	private fun argument(attribute: Attribute, named: Boolean = true) = writer.from(attribute.span.start) {
		fun prefix(name: String) = if (named) "${identifier(name)} = " else ""
		when (attribute) {
			is StaticAttr -> writer.line("${prefix(attribute.name)}{ ${attribute.value?.let(::markupText) ?: "true"} },")
			is ExprAttr -> writer.line("${prefix(attribute.name)}{ ${whole(code(attribute.expr))} },")
			is InterpolatedAttr -> writer.line("${prefix(attribute.name)}{ ${interpolation(attribute.parts)} },")
			is ListAttr -> writer.line("${prefix(attribute.name)}{ ${spaced(attribute.items)} },")
			is EventAttr -> {
				val params = attribute.params?.code
				val head = "${prefix(attribute.name)}{ {${params?.let { " $it ->" }.orEmpty()}"
				withLocals(identifiers(params.orEmpty())) {
					/** A handler that needs the browser stays a prop of the static output, without its body. */
					if (platform == Platform.Jvm && browser.cause(attribute.body.span, locals) != null) writer.line("$head} },")
					else writer.block(head, "} },") { writer.line(code(attribute.call ?: attribute.body)) }
				}
			}
			is BindAttr -> {
				val target = code(attribute.target)
				writer.line("${identifier(attribute.property)} = { $target },")
				writer.line("${changeCallback(attribute.property)} = { ${assignment(attribute.target, target)} },")
			}
			is SpreadAttr, is ThisAttr, is StyleAttr, is RawAttr -> error("rejected by the analyzer: $attribute")
		}
	}

	private fun textOf(expr: Kotlin) = "${use("textOf")}(${code(expr)})"

	private fun spaced(items: List<Kotlin>) = "${use("spaced")}(${items.joinToString { code(it) }})"

	/** The code of a fragment as it goes into the output, and the check that static rendering can run it. */
	/**
	 * The pairs of a spread written `mapOf(a to b, ...)`, which `putAll` takes one by one, or the spread as it is: the map would bring the hash map classes of
	 * Kotlin into the client, 3,000 bytes with Brotli on `todo`.
	 */
	private fun pairsOfMapOf(spread: String): String {
		val call = spread.trim()
		if (!call.startsWith("mapOf(")) return spread
		return if (KotlinScanner(call, diagnostics).closing("mapOf".length) == call.lastIndex) call.substring("mapOf(".length, call.lastIndex) else spread
	}

	private fun code(fragment: Kotlin): String {
		referenced += used(fragment.span)
		if (platform == Platform.Jvm) browser.cause(fragment.span, locals)?.let { cause ->
			diagnostics.error(
				fragment.span,
				"this isn't possible during static rendering because it needs the browser API `$cause`, use it in `mount`, `effect` or an event handler",
			)
		}
		val marked = writer.copied(if (selecting) select(fragment) else fragment.code, fragment.span.start)
		/** A trailing line comment would swallow what follows the fragment. */
		return if ("//" in fragment.code) marked + "\n" else marked
	}

	/** Imports a runtime function and gives its name. */
	private fun use(name: String): String {
		imports += "$RUNTIME.$name"
		return name
	}

	private inline fun withLocals(declared: List<String>, body: () -> Unit) {
		val outerLocals = locals
		val outerDelegated = delegated
		val outerRows = rows
		/** Most lists declare nothing, and copying the names of a large script for each of them takes most of the compilation. */
		if (declared.isNotEmpty()) {
			shadow(declared)
			locals = outerLocals + declared
			delegated = outerDelegated + declared
		}
		body()
		locals = outerLocals
		delegated = outerDelegated
		rows = outerRows
	}

	/** A name declared again no longer reads the row key or the selected value of the loops around. */
	private fun shadow(declared: List<String>) {
		if (rows.isNotEmpty()) rows = rows.filterNot { it.key.root in declared }.map { it.copy(hidden = it.hidden + declared) }
	}

	/** The [name] a `val` condition declares, its `: Type` or nothing, and the shared [value] it holds when that isn't null. */
	private class Bound(val name: String, val type: String, val value: String)

	/** The [key] of a loop around the code, [names] holds the delegated names above that loop, of which [hidden] are declared again. */
	private data class RowKey(val key: LoopKey, val names: Set<String>, val hidden: Set<String>)

	/** A key that is a member of a loop name, `row.id`, and the variable of the selector of each name the rows compare with it. */
	private class LoopKey(val path: String) {
		val root = path.substringBefore('.')
		val selectors = LinkedHashMap<String, String>()

		/** Lazy, since compiling them for every loop of a large component takes a fifth of its compilation, and most rows need neither. */
		val occurrences by lazy { Regex("(?<![\\w.])${Regex.escape(path)}(?![\\w(\\[?.])") }
		val comparison by lazy {
			val key = Regex.escape(path)
			Regex("(?<![\\w.])(?:(\\w+)\\s*==\\s*$key|$key\\s*==\\s*(\\w+))(?![\\w(\\[?.!=])")
		}
	}

	private companion object {
		const val RUNTIME = "io.github.ayfri.lithe"
		const val LITERALS = "__literals"
		/** What a row key is written as to check whether an expression only reads constants and keys. */
		const val ROW_KEY = "__key"

		/** The attributes a bound `<select>` gives the render, which the runtime reads and never writes: `HtmlUi` has the same names. */
		const val SELECT_VALUE = "lithe:value"
		const val SELECT_VALUES = "lithe:values"
		/** The attributes where `"false"` is a state of its own: an empty value or no attribute leave the element to its default, or to its parent. */
		val ENUMERATED = setOf("contenteditable", "draggable", "spellcheck", "writingsuggestions")
		val MEMBER_PATH = Regex("[A-Za-z_]\\w*(?:\\.[A-Za-z_]\\w*)*")
		/** What can come before and after a comparison that is a whole operand. */
		val OPERAND_OPENINGS = listOf("(", "&&", "||", ",")
		val OPERAND_ENDS = listOf(")", "&&", "||", ",")

		/** The functions of `runtime-compose`, written in full since only the modules that compose depend on it. */
		const val COMPOSE = "$RUNTIME.compose"
		const val SUPPRESSED = "\"USELESS_CAST\", \"UNCHECKED_CAST\", \"UNCHECKED_CAST_TO_EXTERNAL_INTERFACE\", \"UNUSED_VARIABLE\", \"NAME_SHADOWING\", " +
			"\"REDUNDANT_ELSE_IN_WHEN\""

		/** Elements a template can't hold as the builder writes them: foreign and raw text content, and the ones whose first newline the parser drops. */
		val UNTEMPLATED = RAW_TEXT_ELEMENTS + NEWLINE_DROPPING_ELEMENTS + setOf("svg", "math", "template", "noscript")

		/** Elements that render nothing, so they never need the custom properties of the style block. */
		val UNRENDERED = setOf("base", "link", "meta", "noscript", "script", "style", "template")

		/** The runtime names a component can write in its own Kotlin. */
		/** What static rendering calls for the values of the page. */
		val STAND_IN_FUNCTIONS = BrowserValues.KEPT.values.toSet()
		val RUNTIME_NAMES = listOf("state", "derived", "ref", "on", "untracked", "onDispose", "uniqueId")
		val BROWSER_NAMES = listOf("mount", "effect")
		val NAMED_ARGUMENT = Regex("^\\s*[A-Za-z_]\\w*\\s*=(?!=)")

		/** Code that gives an element an id while the page runs. */
		val ID_CHANGE = Regex("\\.id\\s*=(?!=)")

		/** A branch that checks one type, with or without a guard: `is Circle`, `is List<*> if x`. */
		val IS_BRANCH = Regex("^is\\s+([\\w.]+(?:<[^,]*>)?\\??)\\s*(?:if\\b[\\s\\S]*)?$")
	}
}

/** The property of the JVM output that holds the stylesheet of a component, a constant outside development builds. */
internal fun stylesName(source: LitheSource) = "${source.componentName}Styles"
