package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.Attribute
import io.github.ayfri.lithe.compiler.AwaitNode
import io.github.ayfri.lithe.compiler.BindAttr
import io.github.ayfri.lithe.compiler.CommentNode
import io.github.ayfri.lithe.compiler.ComponentNode
import io.github.ayfri.lithe.compiler.CssItem
import io.github.ayfri.lithe.compiler.CssParser
import io.github.ayfri.lithe.compiler.CssPiece
import io.github.ayfri.lithe.compiler.Diagnostics
import io.github.ayfri.lithe.compiler.ElementNode
import io.github.ayfri.lithe.compiler.EventAttr
import io.github.ayfri.lithe.compiler.ExprAttr
import io.github.ayfri.lithe.compiler.ExprNode
import io.github.ayfri.lithe.compiler.ForNode
import io.github.ayfri.lithe.compiler.FunNode
import io.github.ayfri.lithe.compiler.HTML_ELEMENTS
import io.github.ayfri.lithe.compiler.HeadNode
import io.github.ayfri.lithe.compiler.HtmlNode
import io.github.ayfri.lithe.compiler.IfNode
import io.github.ayfri.lithe.compiler.Import
import io.github.ayfri.lithe.compiler.InterpolatedAttr
import io.github.ayfri.lithe.compiler.KeyNode
import io.github.ayfri.lithe.compiler.Kotlin
import io.github.ayfri.lithe.compiler.KotlinScanner
import io.github.ayfri.lithe.compiler.LOOP_HEADER
import io.github.ayfri.lithe.compiler.ListAttr
import io.github.ayfri.lithe.compiler.Node
import io.github.ayfri.lithe.compiler.RawAttr
import io.github.ayfri.lithe.compiler.RenderNode
import io.github.ayfri.lithe.compiler.Span
import io.github.ayfri.lithe.compiler.SpreadAttr
import io.github.ayfri.lithe.compiler.StaticAttr
import io.github.ayfri.lithe.compiler.StyleAttr
import io.github.ayfri.lithe.compiler.StyleEntry
import io.github.ayfri.lithe.compiler.TextNode
import io.github.ayfri.lithe.compiler.ThisAttr
import io.github.ayfri.lithe.compiler.VAL_BINDING
import io.github.ayfri.lithe.compiler.ValNode
import io.github.ayfri.lithe.compiler.ValuePart
import io.github.ayfri.lithe.compiler.TryNode
import io.github.ayfri.lithe.compiler.VariableNode
import io.github.ayfri.lithe.compiler.WhenNode
import io.github.ayfri.lithe.compiler.changeCallback

private const val RUNTIME = "io.github.ayfri.lithe"
private val BLOCK_KEYWORD = Regex("(?<![\\w])@(?:if|else|for|when|key|await|pending|try|catch|html|raw|val|fun)\\b")
private val WORD = Regex("[^\\s\"'{}]+")
private val CSS_CLASS = Regex("\\.(-?[A-Za-z_\\x{80}-\\x{10FFFF}][\\w\\x{80}-\\x{10FFFF}-]*)")
/** The strings are possessive: Java matches a repeated group by recursion, which a data URI overflowed. */
private val CSS_OPAQUE = Regex("/\\*[\\s\\S]*?(?:\\*/|$)|\"(?:[^\"\\\\\\n]++|\\\\.)*+\"?|'(?:[^'\\\\\\n]++|\\\\.)*+'?")

/** What every name of [file] stands for, [project] telling what the other files declare. */
fun index(file: EditorFile, project: Project): FileIndex = Indexer(file, project).index()

/** The `$name` and `${a, b}` of the style blocks, whose code reads the script. */
private fun styleValues(items: List<CssItem>): List<CssPiece.Value> = items.flatMap { item ->
	when (item) {
		is CssItem.Rule -> item.prelude.filterIsInstance<CssPiece.Value>() + styleValues(item.items)
		is CssItem.Statement -> item.pieces.filterIsInstance<CssPiece.Value>()
	}
}

/** The names of the class selectors of the CSS in [span], whose Kotlin [values] hold none. */
private fun selectorClasses(content: String, span: Span, values: List<CssPiece.Value>): List<Span> {
	val text = StringBuilder(content.substring(span.start, span.end))
	for (value in values) for (at in value.span.start until value.span.end) text.setCharAt(at - span.start, ' ')
	val css = CSS_OPAQUE.replace(text) { " ".repeat(it.value.length) }
	val found = ArrayList<Span>()
	var segment = 0
	for ((index, char) in css.withIndex()) {
		/** A selector is what comes before a `{`, anything else ends with `;` or `}`. */
		if (char == '{') for (match in CSS_CLASS.findAll(css.substring(segment, index))) {
			val name = match.groups[1]!!.range
			found += Span(span.start + segment + name.first, span.start + segment + name.last + 1)
		}
		if (char == '{' || char == '}' || char == ';') segment = index + 1
	}
	return found
}

private class Indexer(private val file: EditorFile, private val project: Project) {
	private val content = file.content
	private val builder = IndexBuilder(file, project)
	private val tree = file.source.tree
	private val own = project.componentOf(file.key) ?: Component(file)
	private val packageName = file.source.packageName
	private val classes = HashSet<String>()
	/** The text written as it is: the content of a raw element, or of a `@raw { }` block between its braces. */
	private val literal = ArrayList<Span>()

	fun index(): FileIndex {
		val whole = Span(0, content.length)
		/** Kotlin looks a name up in the explicit imports and the file, then in its package, then in the wildcard imports. */
		val wildcard = builder.scope(whole, null)
		val sibling = builder.scope(whole, wildcard)
		val top = builder.scope(whole, sibling)

		/** The generated code imports the runtime, whose declarations a component names without an import. */
		for ((name, declaration) in project.kotlinByName) {
			if (name == "$RUNTIME.${declaration.text}") builder.name(wildcard, declaration.text, declaration.id, 0)
		}
		for (component in project.components.filter { it.source.packageName == packageName }) builder.name(sibling, component.name, component.id, 0)
		builder.name(sibling, own.name, own.id, 0)
		for (kotlin in project.kotlin.filter { it.packageName == packageName }) {
			for (declaration in kotlin.declarations) builder.name(sibling, declaration.text, declaration.id, 0)
		}
		for (import in tree.imports) import(import, top, wildcard)

		for (declaration in own.propDeclarations) {
			builder.declarations[declaration.id] = declaration
			builder.name(top, declaration.text, declaration.id, 0)
			builder.occurrences += Occurrence(declaration.name, declaration.id, Form.Declaration)
			builder.tokens += Token(declaration.name, TokenType.Property, setOf(TokenModifier.Declaration))
			/** `prop val` and the `*` of a rest prop. */
			for (word in lex(content, Span(declaration.full.start, declaration.name.start))) {
				if (word.kind != LexKind.Symbol && word.kind != LexKind.Newline) builder.token(word.span, TokenType.Keyword)
			}
		}
		for (chunk in tree.script) KotlinResolver(builder, chunk.span).hoist(top, 0)
		for (prop in tree.props) {
			val written = own.propDeclarations.firstOrNull { it.full == prop.span } ?: continue
			kotlin(Span(written.name.end, prop.span.end), top)
		}
		for (chunk in tree.script) kotlin(chunk.span, top)

		styles(top)
		val markup = builder.scope(whole, top)
		nodes(tree.markup, markup)
		val raw = rawBlocks(content)
		for (match in BLOCK_KEYWORD.findAll(content)) {
			if (raw.none { match.range.first in it }) builder.token(Span(match.range.first, match.range.last + 1), TokenType.Keyword)
		}
		braces()
		return builder.build()
	}

	/** The braces of the expressions and blocks of the markup. The ones of a script, a style block, a comment or raw text are not Lithe's. */
	private fun braces() {
		val text = outline(file.source).walk().filter { it.kind == PartKind.Script || it.kind == PartKind.Style || it.kind == PartKind.Comment }
			.map { it.span }.toList() + literal
		for (at in content.indices) {
			if ((content[at] == '{' || content[at] == '}') && text.none { at >= it.start && at < it.end }) builder.token(Span(at, at + 1), TokenType.Operator)
		}
	}

	private fun kotlin(span: Span, scope: ScopeNames) = KotlinResolver(builder, span).run(scope)

	private fun kotlin(code: Kotlin?, scope: ScopeNames) {
		if (code != null) kotlin(code.span, scope)
	}

	private fun import(import: Import, top: ScopeNames, wildcard: ScopeNames) {
		val words = lex(content, import.code.span).filter { it.kind != LexKind.Comment && it.kind != LexKind.Newline }
		words.firstOrNull()?.let { builder.token(it.span, TokenType.Keyword) }
		val alias = words.indexOfFirst { it.text == "as" }
		val path = words.subList(minOf(1, words.size), if (alias < 0) words.size else alias).filter { it.text != ";" }
		val last = path.lastOrNull() ?: return
		if (last.text == "*") {
			val prefix = path.dropLast(2).joinToString("") { it.text }
			for (component in project.components.filter { it.source.packageName == prefix }) builder.name(wildcard, component.name, component.id, 0)
			for (kotlin in project.kotlin.filter { it.packageName == prefix }) {
				for (declaration in kotlin.declarations) builder.name(wildcard, declaration.text, declaration.id, 0)
			}
			return
		}
		val written = path.joinToString("") { it.text }.replace("`", "")
		val target = project.componentsByName[written]?.id ?: project.kotlinByName[written]?.id
		if (target != null) builder.use(last.span, target)
		val renamed = words.getOrNull(alias + 1)?.takeIf { alias >= 0 }
		when {
			renamed != null -> builder.declare(top, renamed.span, SymbolKind.Import, from = 0, target = target)
			target != null -> builder.name(top, last.text.trim('`'), target, 0)
			/** Something of a library, or of a build the editor doesn't read. */
			else -> builder.declare(top, last.span, SymbolKind.Import, from = 0)
		}
	}

	private fun styles(top: ScopeNames) {
		/** The build reports what is wrong with the CSS. */
		val diagnostics = Diagnostics(file.source)
		val scanner = KotlinScanner(content, diagnostics)
		for (block in tree.styles) {
			val values = styleValues(CssParser(content, scanner, diagnostics, block.content).parse())
			for (value in values) {
				val braced = content[value.span.start + 1] == '{'
				builder.token(Span(value.span.start, value.span.start + if (braced) 2 else 1), TokenType.Operator)
				if (braced) builder.token(Span(value.span.end - 1, value.span.end), TokenType.Operator)
				for (item in value.items) kotlin(item, top)
			}
			for (span in selectorClasses(content, block.content, values)) {
				val name = content.substring(span.start, span.end)
				val id = SymbolId.OfStyleClass(file.key, name)
				val first = classes.add(name)
				if (first) builder.declarations[id] = Declaration(id, name, SymbolKind.StyleClass, file, span, span)
				builder.occurrences += Occurrence(span, id, if (first) Form.Declaration else Form.Plain)
			}
		}
	}

	private fun nodes(list: List<Node>, scope: ScopeNames) {
		/** A `@fun` is usable in its whole list, so it is declared first, with the parameters its calls name. */
		val functions = list.filterIsInstance<FunNode>().map { node ->
			val body = builder.scope(node.span, scope)
			val params = node.params.mapNotNull { parameter ->
				val at = content.lastIndexOf(parameter.name, parameter.type.span.start - 1)
				if (at < node.span.start) null else builder.declare(body, Span(at, at + parameter.name.length), SymbolKind.Parameter)
			}
			val at = content.indexOf(node.name, node.span.start + "@fun".length)
			val name = Span(at, at + node.name.length)
			builder.declare(scope, name, SymbolKind.LocalMarkup, node.span, from = scope.span.start, params = params)
			node to body
		}.toMap()
		for (node in list) node(node, scope, functions[node])
	}

	private fun block(nodes: List<Node>, span: Span, scope: ScopeNames) = nodes(nodes, builder.scope(span, scope))

	/** The name a `val name = value` condition declares for [children], whose value is read outside of them. */
	private fun condition(code: Kotlin?, span: Span, scope: ScopeNames): ScopeNames {
		val binding = code?.let { VAL_BINDING.find(it.code) } ?: return scope.also { kotlin(code, it) }
		val name = binding.groups[1]!!.range
		val type = binding.groups[2]?.range
		if (type != null) kotlin(Span(code.span.start + type.first, code.span.start + type.last + 1), scope)
		kotlin(Span(code.span.start + binding.range.last + 1, code.span.end), scope)
		val inside = builder.scope(span, scope)
		builder.token(Span(code.span.start, code.span.start + "val".length), TokenType.Keyword)
		val equals = code.span.start + binding.value.lastIndexOf('=')
		builder.token(Span(equals, equals + 1), TokenType.Operator)
		builder.declare(inside, Span(code.span.start + name.first, code.span.start + name.last + 1), SymbolKind.Value, from = span.start)
		return inside
	}

	private fun node(node: Node, scope: ScopeNames, function: ScopeNames?) {
		when (node) {
			is TextNode -> if (content.startsWith("@raw", node.span.start)) literal += Span(content.indexOf('{', node.span.start) + 1, node.span.end - 1)
			is CommentNode -> Unit
			is ExprNode -> kotlin(node.expr, scope)
			is HtmlNode -> kotlin(node.expr, scope)
			is HeadNode -> block(node.children, node.span, scope)
			is ElementNode -> element(node, scope)
			is ComponentNode -> component(node, scope)
			/** The parser reads a variable tag as an element, the analyzer makes this node. */
			is VariableNode -> Unit
			is IfNode -> for (branch in node.branches) nodes(branch.children, builder.scope(branch.span, condition(branch.condition, branch.span, scope)))
			is ForNode -> {
				val header = node.header
				val loop = builder.scope(node.span, scope)
				val match = LOOP_HEADER.find(header.code)
				if (match == null) kotlin(header, scope)
				else {
					val pattern = match.groups[1]!!.range
					val type = match.groups[2]?.range
					if (type != null) kotlin(Span(header.span.start + type.first, header.span.start + type.last + 1), scope)
					kotlin(Span(header.span.start + match.range.last + 1, header.span.end), scope)
					for (word in lex(content, Span(header.span.start + pattern.first, header.span.start + pattern.last + 1))) {
						if (word.kind == LexKind.Identifier && word.text != "_") builder.declare(loop, word.span, SymbolKind.Value)
					}
					builder.token(Span(header.span.start + match.value.lastIndexOf("in"), header.span.start + match.value.lastIndexOf("in") + 2), TokenType.Keyword)
				}
				node.key?.let { key ->
					/** The parser keeps only the value of `key = value`, which the name and the `=` before it complete as in a named argument. */
					val equals = content.lastIndexOf('=', key.span.start - 1)
					val name = content.lastIndexOf("key", equals)
					builder.token(Span(name, name + "key".length), TokenType.Parameter)
					builder.token(Span(equals, equals + 1), TokenType.Operator)
				}
				kotlin(node.key, loop)
				nodes(node.children, builder.scope(node.span, loop))
				block(node.empty, node.span, scope)
			}
			is KeyNode -> {
				kotlin(node.value, scope)
				block(node.children, node.span, scope)
			}
			is WhenNode -> {
				val subject = condition(node.subject, node.span, scope)
				for (branch in node.branches) {
					kotlin(branch.condition, subject)
					block(branch.children, branch.span, subject)
				}
			}
			is ValNode -> {
				kotlin(node.type, scope)
				kotlin(node.value, scope)
				val at = content.indexOf(node.name, node.span.start + "@val".length)
				builder.declare(scope, Span(at, at + node.name.length), SymbolKind.Value, node.span, from = node.span.end)
			}
			is FunNode -> {
				val body = function ?: return
				for (parameter in node.params) {
					kotlin(parameter.type, scope)
					kotlin(parameter.default, body)
				}
				nodes(node.children, builder.scope(node.span, body))
			}
			is AwaitNode -> {
				val loaded = condition(node.header, node.span, scope)
				block(node.children, node.span, loaded)
				node.pending?.let { block(it, node.span, scope) }
				node.catch?.let { catch ->
					val inside = builder.scope(catch.span, scope)
					val at = content.indexOf(catch.name, content.indexOf('(', catch.span.start))
					if (catch.name.isNotEmpty() && at >= 0) builder.declare(inside, Span(at, at + catch.name.length), SymbolKind.Parameter)
					nodes(catch.children, inside)
				}
			}
			is TryNode -> {
				block(node.children, node.span, scope)
				node.catch?.let { catch ->
					val inside = builder.scope(catch.span, scope)
					for (name in listOfNotNull(catch.error, catch.retry)) {
						val at = content.indexOf(name, catch.span.start + "@catch".length)
						if (at >= 0) builder.declare(inside, Span(at, at + name.length), SymbolKind.Parameter)
					}
					nodes(catch.children, inside)
				}
			}
			is RenderNode -> render(node, scope)
		}
	}

	private fun render(node: RenderNode, scope: ScopeNames) {
		val name = Span(node.span.start + 1, node.span.start + 1 + node.name.length)
		val symbol = scope.find(node.name, node.span.start)
		if (symbol != null) builder.occurrences += Occurrence(name, symbol)
		builder.token(Span(node.span.start, name.end), TokenType.Markup)
		if (node.args != null) KotlinResolver(builder, Span(name.end, node.span.end)).call(scope, symbol, name)
	}

	private fun element(node: ElementNode, scope: ScopeNames) {
		val variable = node.tag.takeIf { it.isNotEmpty() && it !in HTML_ELEMENTS && !node.rawText }?.let { scope.find(it, node.span.start) }
		if (variable != null) for (span in tagNames(content, node.span, node.tag)) {
			builder.occurrences += Occurrence(span, variable)
			builder.token(span, TokenType.Markup)
		}
		if (node.rawText) literal += node.children.map { it.span }
		kotlin(node.dynamic, scope)
		for (attribute in node.attributes) attribute(attribute, scope, null)
		if (variable == null) node.attributes.filter { it.name == "class" }.forEach(::classNames)
		block(node.children, node.span, scope)
	}

	private fun component(node: ComponentNode, scope: ScopeNames) {
		val symbol = scope.find(node.name, node.span.start)
		for (span in tagNames(content, node.span, node.name)) {
			if (symbol != null) builder.occurrences += Occurrence(span, symbol)
			builder.token(span, TokenType.Component)
		}
		/** An alias stands for the component it imports. */
		val target = project.component(symbol) ?: project.component(symbol?.let(builder::declaration)?.target)
		for (attribute in node.attributes) attribute(attribute, scope, target)
		block(node.children, node.span, scope)
		for (fill in node.fills) {
			val inside = builder.scope(fill.span, scope)
			if (content.startsWith("@${fill.name}", fill.span.start)) {
				val name = Span(fill.span.start + 1, fill.span.start + 1 + fill.name.length)
				if (target?.prop(fill.name) != null) builder.occurrences += Occurrence(name, SymbolId.OfProp(target.file.key, fill.name))
				builder.token(Span(fill.span.start, name.end), TokenType.Markup)
			}
			fill.params?.let { KotlinResolver(builder, it.span).parameters(inside) }
			nodes(fill.children, inside)
		}
	}

	private fun attribute(attribute: Attribute, scope: ScopeNames, component: Component?) {
		val before = builder.occurrences.size
		val shorthand = content.getOrNull(attribute.span.start) == '{'
		when (attribute) {
			is StaticAttr -> Unit
			is ExprAttr -> {
				kotlin(attribute.expr, scope)
				if ("::" in attribute.expr.code) written(before)
			}
			is InterpolatedAttr -> attribute.parts.filterIsInstance<ValuePart.Expr>().forEach { kotlin(it.expr, scope) }
			is ListAttr -> {
				attribute.items.forEach { kotlin(it, scope) }
				/** The commas between the entries, which no entry holds. */
				for ((first, second) in attribute.items.zipWithNext()) {
					val comma = content.indexOf(',', first.span.end)
					if (comma in first.span.end until second.span.start) builder.token(Span(comma, comma + 1), TokenType.Operator)
				}
			}
			is SpreadAttr -> kotlin(attribute.expr, scope)
			is EventAttr -> {
				val inside = builder.scope(attribute.span, scope)
				attribute.params?.let { KotlinResolver(builder, it.span).parameters(inside) }
				kotlin(attribute.body, inside)
			}
			is ThisAttr -> {
				val inside = builder.scope(attribute.span, scope)
				/** The `it` of a `@mount` block without parameter shares the span of the body. */
				attribute.params?.takeIf { it.span != attribute.body.span }?.let { KotlinResolver(builder, it.span).parameters(inside) }
				kotlin(attribute.body, inside)
				if (attribute.params == null) written(before)
				builder.token(Span(attribute.span.start, attribute.span.start + attribute.name.length), TokenType.Keyword)
			}
			is BindAttr -> kotlin(attribute.target, scope)
			is StyleAttr -> attribute.entries.filterIsInstance<StyleEntry.Expr>().forEach { kotlin(it.expr, scope) }
			is RawAttr -> builder.token(attribute.span, TokenType.Keyword)
		}

		var name = Span(attribute.span.start, attribute.span.start + attribute.name.length)
		var value: String? = null
		if (shorthand) {
			if (attribute !is ExprAttr) return
			val at = content.lastIndexOf(attribute.name, attribute.expr.span.end - attribute.name.length)
			name = Span(at, at + attribute.name.length)
			value = attribute.expr.code
			/** The value now stands in the braces of a shorthand, which a rename has to spell out. */
			for (index in before until builder.occurrences.size) {
				val found = builder.occurrences[index]
				if (found.span == name) builder.occurrences[index] =
					Occurrence(found.span, found.symbol, Form.Shorthand(attribute.span, attribute.name, value, namesAttribute = false), found.write)
			}
		}
		if (component == null) return
		val given = if (attribute is EventAttr) attribute.event else attribute.name
		if (attribute is EventAttr) name = Span(attribute.span.start + 1, attribute.span.start + 1 + attribute.event.length)
		if (!content.startsWith(given, name.start)) return
		val prop = component.prop(given)
		val bound = component.props.firstOrNull { it.mutable && changeCallback(it.name) == given }
		val form = if (value != null) Form.Shorthand(attribute.span, attribute.name, value, namesAttribute = true) else Form.Plain
		if (prop != null) builder.occurrences += Occurrence(name, SymbolId.OfProp(component.file.key, prop.name), form)
		else if (bound != null) builder.occurrences += Occurrence(name, SymbolId.OfProp(component.file.key, bound.name), Form.ChangeCallback)
	}

	/** Marks the names found since [from] as written, the ones of a binding and of a `@ref`. */
	private fun written(from: Int) {
		for (index in from until builder.occurrences.size) {
			val found = builder.occurrences[index]
			builder.occurrences[index] = Occurrence(found.span, found.symbol, found.form, write = true)
		}
	}

	/** The classes of an element that a style block selects: the words of a quoted value, and of the strings that are a value of a list. */
	private fun classNames(attribute: Attribute) {
		if (classes.isEmpty()) return
		fun words(span: Span) {
			for (match in WORD.findAll(content.substring(span.start, span.end))) {
				if (match.value !in classes) continue
				val at = span.start + match.range.first
				builder.occurrences += Occurrence(Span(at, at + match.value.length), SymbolId.OfStyleClass(file.key, match.value))
			}
		}
		fun strings(code: Kotlin) {
			val found = lex(content, code.span).filter { it.kind != LexKind.Newline && it.kind != LexKind.Comment }
			for ((index, lexeme) in found.withIndex()) {
				val before = found.getOrNull(index - 1)?.text
				if (lexeme.kind == LexKind.Text && (before == null || before == "else" || before == ")" || before == "->")) words(lexeme.span)
			}
		}
		when (attribute) {
			is StaticAttr -> {
				val equals = content.indexOf('=', attribute.span.start)
				if (attribute.value != null && equals in attribute.span.start until attribute.span.end) words(Span(equals + 1, attribute.span.end))
			}
			is InterpolatedAttr -> {
				var from = content.indexOf('=', attribute.span.start) + 1
				for (part in attribute.parts.filterIsInstance<ValuePart.Expr>()) {
					words(Span(from, content.lastIndexOf('{', part.expr.span.start)))
					from = content.indexOf('}', part.expr.span.end) + 1
				}
				words(Span(from, attribute.span.end))
			}
			is ExprAttr -> strings(attribute.expr)
			is ListAttr -> attribute.items.forEach(::strings)
			else -> Unit
		}
	}
}
