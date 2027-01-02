package io.github.ayfri.lithe.compiler

/** A verbatim slice of Kotlin code, [span] anchors it in the source so later phases can map errors back. */
data class Kotlin(val code: String, val span: Span)

/** The part of this text that [span] covers. */
internal fun String.at(span: Span) = substring(span.start, span.end)

internal fun String.kotlinAt(span: Span) = Kotlin(at(span), span)

/** What follows the first [offset] characters, the value of a `val name = value` condition for instance. */
internal fun Kotlin.from(offset: Int) = Kotlin(code.substring(offset), Span(span.start + offset, span.end))

internal val IDENTIFIER = Regex("[A-Za-z_]\\w*")

/** An attribute that can hold a handler: `onclick`, `onSelect`, `onitem-picked`. */
internal val HANDLER_NAME = Regex("on[A-Za-z][\\w:.-]*")

/** The names a pattern like `item`, `a, b` or `(a, _)` declares. */
internal fun identifiers(pattern: String) = IDENTIFIER.findAll(pattern).map { it.value }.filterNot { it == "_" }.toList()

data class LitheFile(
	val imports: List<Import>,
	val props: List<Prop>,
	val script: List<Kotlin>,
	val markup: List<Node>,
	val styles: List<StyleBlock>,
	val page: PageOptions? = null,
	val suppressions: List<Suppression> = emptyList(),
	/** The warnings of Kotlin that `@file:Suppress` names, which the generated file silences. */
	val kotlinSuppressed: List<String> = emptyList(),
	/** The `@Suppress` and `@file:Suppress` that no Kotlin of [script] holds. */
	val annotations: List<Span> = emptyList(),
)

/**
 * The `<page />` of a file that is a page of a Kobweb site, see [kobwebPage]: whether `kobweb export` writes its content ([prerender], null when the
 * file doesn't say), the [route] Kobweb gives it instead of the one of its file, and its [layout].
 */
data class PageOptions(val prerender: Boolean?, val route: String?, val layout: String?, val span: Span)

/** An `import` of the script, [path] being what it imports, without its alias: `ui.Button`, `ui.*`. */
data class Import(val code: Kotlin, val path: String, val simpleName: String)

/** A `prop val|var name: type = default`, [mutable] is true for `prop var` and [rest] for the `*prop` that receives the other attributes. */
data class Prop(val name: String, val type: Kotlin, val default: Kotlin?, val mutable: Boolean, val span: Span, val rest: Boolean = false)

/** A top-level `<style>` or `<style global>` block, [content] spans the CSS between the tags. */
data class StyleBlock(val css: String, val span: Span, val global: Boolean, val content: Span)

sealed interface Node {
	val span: Span
}

/** Text with character references decoded, the content of `@raw` is included. */
data class TextNode(val value: String, override val span: Span) : Node

data class ExprNode(val expr: Kotlin, override val span: Span) : Node

data class CommentNode(val text: String, override val span: Span) : Node

/**
 * [rawText] is true when the content was not parsed (`<script>`, `<style>` and elements with `@raw`), it is then one [TextNode]. [dynamic] is the
 * expression of a `<{...}>` element, whose [tag] is empty.
 */
data class ElementNode(
	val tag: String,
	val attributes: List<Attribute>,
	val children: List<Node>,
	val rawText: Boolean,
	override val span: Span,
	val dynamic: Kotlin? = null,
) : Node {
	/** The tag as error messages show it. */
	val label get() = tag.ifEmpty { "{...}" }
}

/**
 * [children] is the loose content between the tags, [fills] holds the named fills and the default lambda (named `children`). The analyzer moves the
 * attributes a component gives to its rest prop from [attributes] to [rest].
 */
data class ComponentNode(
	val name: String,
	val attributes: List<Attribute>,
	val children: List<Node>,
	val fills: List<Fill>,
	override val span: Span,
	val rest: RestArguments? = null,
	/**
	 * A prop of the component that a tag giving none names with its default, `Counter(step = null)`: a Kobweb site also has a composable `Counter` whose
	 * parameters all have defaults, and Kotlin finds a call that names nothing ambiguous between the two.
	 */
	val defaulted: String? = null,
) : Node

/** The attributes and listeners a parent gives to the [prop] of a component. */
data class RestArguments(val prop: RestProp, val attributes: List<Attribute>)

data class IfNode(val branches: List<Branch>, override val span: Span) : Node

/** A branch of an `@if`, [condition] is null for the final `@else`. */
data class Branch(val condition: Kotlin?, val children: List<Node>, val span: Span)

/** [empty] is the content of the `@else` block, which shows while there is no item. */
data class ForNode(val header: Kotlin, val key: Kotlin?, val children: List<Node>, val empty: List<Node>, override val span: Span) : Node

data class KeyNode(val value: Kotlin, val children: List<Node>, override val span: Span) : Node

data class WhenNode(val subject: Kotlin?, val branches: List<WhenBranch>, override val span: Span) : Node

/** A branch of an `@when`, [condition] is what comes before its `->`, `else` included. */
data class WhenBranch(val condition: Kotlin, val children: List<Node>, val span: Span)

/** `@val name: type = value`, visible to the nodes after it in the same list. */
data class ValNode(val name: String, val type: Kotlin?, val value: Kotlin, override val span: Span) : Node

/** `@fun name(params) { }`, local markup that the nodes after it render with `@name(...)`. */
data class FunNode(val name: String, val params: List<Parameter>, val children: List<Node>, override val span: Span) : Node

data class Parameter(val name: String, val type: Kotlin, val default: Kotlin?)

/** A lowercase tag naming a declared variable, which is called with its attributes in order. A [composable] one is composed into a host element. */
data class VariableNode(val name: String, val attributes: List<Attribute>, override val span: Span, val composable: Boolean = false) : Node

/** `@await (val name = expression) { } @pending { } @catch (e) { }`, [header] is what the parentheses hold and [children] the first block. */
data class AwaitNode(val header: Kotlin, val children: List<Node>, val pending: List<Node>?, val catch: Catch?, override val span: Span) : Node

/** The `@catch (name) { }` of an `@await`. */
data class Catch(val name: String, val children: List<Node>, val span: Span)

/**
 * `@try { } @catch { error, retry -> }`: the content, and what shows in its place when building or updating it throws. [catch] names the error and the
 * function that builds the content again, either of which may be left out. [catch] is null without a `@catch`: nothing shows when the content throws.
 */
data class TryNode(val children: List<Node>, val catch: TryCatch?, override val span: Span) : Node

/** The `@catch { error, retry -> }` of a `@try`, [error] and [retry] are null when the head doesn't name them. */
data class TryCatch(val error: String?, val retry: String?, val children: List<Node>, val span: Span)

data class HtmlNode(val expr: Kotlin, override val span: Span) : Node

data class HeadNode(val children: List<Node>, override val span: Span) : Node

/** `@children()` or `@row(user)`, [args] is null for a `@name` without parentheses, which the analyzer turns into text. */
data class RenderNode(val name: String, val args: Kotlin?, override val span: Span) : Node

/** The content of a `{ }` block that fills a children prop of a component, with the parameters it takes. */
data class Fill(val name: String, val params: Kotlin?, val children: List<Node>, val span: Span)

sealed interface Attribute {
	val name: String
	val span: Span
}

/** [value] is null for a bare attribute. */
data class StaticAttr(override val name: String, val value: String?, override val span: Span) : Attribute

/** `name={expr}` and the `{name}` shorthand. */
data class ExprAttr(override val name: String, val expr: Kotlin, override val span: Span) : Attribute

/** A quoted value with at least one dynamic part. */
data class InterpolatedAttr(override val name: String, val parts: List<ValuePart>, override val span: Span) : Attribute

sealed interface ValuePart {
	data class Literal(val text: String) : ValuePart
	data class Expr(val expr: Kotlin) : ValuePart
}

/** `name={a, b}`, joined with spaces without the `null` and blank entries. */
data class ListAttr(override val name: String, val items: List<Kotlin>, override val span: Span) : Attribute

data class SpreadAttr(val expr: Kotlin, override val span: Span) : Attribute {
	override val name get() = "*"
}

/** `onclick { }`, `onclick={event -> }` or `onclick={::save}`. On a component, [name] is the one of a prop. */
data class EventAttr(override val name: String, val params: Kotlin?, val body: Kotlin, override val span: Span) : Attribute {
	/** What an element listens to: `click`. */
	val event get() = name.removePrefix("on")

	/**
	 * What a handler written as a reference runs, with the event as `it`: `::save` is `save(it)` and `form::save` is `form.save(it)`, null for any other
	 * code. The call is written where a listener is built, so no function reference reaches the output, which would bring Kotlin's reflection support
	 * into the client.
	 */
	val call: Kotlin?
		get() {
			val (receiver, function) = HANDLER_REFERENCE.matchEntire(body.code.trim())?.takeIf { params == null }?.destructured ?: return null
			return Kotlin(if (receiver.isEmpty()) "$function(it)" else "$receiver.$function(it)", body.span)
		}

	/** The name a handler reads without calling it, `save` or `form.save`: an error, since the event would do nothing. */
	val uncalled get() = body.code.trim().takeIf { params == null && NAME_PATH.matches(it) }

	private companion object {
		const val PATH = "[A-Za-z_]\\w*(?:\\s*\\.\\s*[A-Za-z_]\\w*)*"
		val HANDLER_REFERENCE = Regex("($PATH)?\\s*::\\s*([A-Za-z_]\\w*)")
		val NAME_PATH = Regex(PATH)
	}
}

/** `value={::name}`, which the analyzer reads from the [ExprAttr] it looks like, [target] is what the binding assigns. */
data class BindAttr(val property: String, val target: Kotlin, override val span: Span) : Attribute {
	override val name get() = property
}

/** `@ref={variable}`, where [params] is null, or `@mount={ }`. */
data class ThisAttr(val params: Kotlin?, val body: Kotlin, override val span: Span) : Attribute {
	override val name get() = if (params == null) "@ref" else "@mount"
}

/** The `style={...}` of an element, which the analyzer reads from the [ExprAttr] or [ListAttr] it looks like. */
data class StyleAttr(val entries: List<StyleEntry>, override val span: Span) : Attribute {
	override val name get() = "style"
}

sealed interface StyleEntry {
	/** A bare identifier, a property named after it in kebab-case. */
	data class Shorthand(val ident: String, val kebab: String) : StyleEntry
	data class Expr(val expr: Kotlin) : StyleEntry
}

/** The `@raw` attribute of a component tag, an element consumes it into [ElementNode.rawText]. */
data class RawAttr(override val span: Span) : Attribute {
	override val name get() = "@raw"
}

/** Applies [transform] to every list of children of this node, other nodes are returned as they are. */
fun Node.withChildren(transform: (List<Node>) -> List<Node>): Node = when (this) {
	is ElementNode -> copy(children = transform(children))
	is ComponentNode -> copy(children = transform(children), fills = fills.map { it.withChildren(transform) })
	is IfNode -> copy(branches = branches.map { it.copy(children = transform(it.children)) })
	is ForNode -> copy(children = transform(children), empty = transform(empty))
	is KeyNode -> copy(children = transform(children))
	is WhenNode -> copy(branches = branches.map { it.copy(children = transform(it.children)) })
	is AwaitNode -> copy(children = transform(children), pending = pending?.let(transform), catch = catch?.let { it.copy(children = transform(it.children)) })
	is TryNode -> copy(children = transform(children), catch = catch?.let { it.copy(children = transform(it.children)) })
	is HeadNode -> copy(children = transform(children))
	is FunNode -> copy(children = transform(children))
	is TextNode, is ExprNode, is CommentNode, is HtmlNode, is RenderNode, is ValNode, is VariableNode -> this
}

private fun Fill.withChildren(transform: (List<Node>) -> List<Node>) = copy(children = transform(children))
