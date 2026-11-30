package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.Attribute
import io.github.ayfri.lithe.compiler.AwaitNode
import io.github.ayfri.lithe.compiler.BindAttr
import io.github.ayfri.lithe.compiler.CommentNode
import io.github.ayfri.lithe.compiler.ComponentNode
import io.github.ayfri.lithe.compiler.ElementNode
import io.github.ayfri.lithe.compiler.EventAttr
import io.github.ayfri.lithe.compiler.ExprAttr
import io.github.ayfri.lithe.compiler.ExprNode
import io.github.ayfri.lithe.compiler.ForNode
import io.github.ayfri.lithe.compiler.FunNode
import io.github.ayfri.lithe.compiler.HeadNode
import io.github.ayfri.lithe.compiler.HtmlNode
import io.github.ayfri.lithe.compiler.IfNode
import io.github.ayfri.lithe.compiler.InterpolatedAttr
import io.github.ayfri.lithe.compiler.KeyNode
import io.github.ayfri.lithe.compiler.Kotlin
import io.github.ayfri.lithe.compiler.ListAttr
import io.github.ayfri.lithe.compiler.LitheSource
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
import io.github.ayfri.lithe.compiler.ValNode
import io.github.ayfri.lithe.compiler.ValuePart
import io.github.ayfri.lithe.compiler.TryNode
import io.github.ayfri.lithe.compiler.VariableNode
import io.github.ayfri.lithe.compiler.WhenNode

enum class PartKind { File, Script, Style, StyleRule, Element, Component, Block, LocalMarkup, Value, Fill, Attribute, Code, Comment }

/**
 * A piece of a `.lithe` file and what it holds: [span] is the whole piece, [selection] what names it, and [tags] the names of its start and end tags.
 * [children] are in order and inside [span].
 */
class Part(
	val kind: PartKind,
	val name: String,
	val span: Span,
	val selection: Span = span,
	val children: List<Part> = emptyList(),
	val tags: List<Span> = emptyList(),
) {
	fun walk(): Sequence<Part> = sequenceOf(this) + children.asSequence().flatMap { it.walk() }
}

private val SCRIPT_BLOCK = Regex("<script\\s+kotlin\\s*>[\\s\\S]*?(?:</script\\s*>|$)")
private val CSS_COMMENT = Regex("/\\*[\\s\\S]*?(?:\\*/|$)")

/** The tree of what the parser reads of [source]. */
fun outline(source: LitheSource): Part = source.outline

internal fun readOutline(source: LitheSource): Part {
	val content = source.content
	val file = source.tree
	val script = SCRIPT_BLOCK.find(content)?.let { match ->
		val span = Span(match.range.first, match.range.last + 1)
		Part(PartKind.Script, "script", span, Span(span.start + 1, span.start + "<script".length), file.script.map { Part(PartKind.Code, "", it.span) })
	}
	val styles = file.styles.map { block ->
		val name = if (block.global) "style global" else "style"
		Part(PartKind.Style, name, block.span, Span(block.span.start + 1, block.span.start + "<style".length), rules(content, block.content))
	}
	val children = (listOfNotNull(script) + Outliner(content).parts(file.markup) + styles).sortedBy { it.span.start }
	return Part(PartKind.File, source.componentName, Span(0, content.length), Span(0, 0), children)
}

/** The rules of the CSS in [span], each with the ones nested in it. */
private fun rules(content: String, span: Span): List<Part> {
	val css = CSS_COMMENT.replace(content.substring(span.start, span.end)) { " ".repeat(it.value.length) }
	class Open(val selector: Span, val name: String, val children: ArrayList<Part> = ArrayList())

	val open = ArrayList<Open>()
	val top = ArrayList<Part>()
	var segment = 0
	for ((index, char) in css.withIndex()) {
		when (char) {
			'{' -> {
				val text = css.substring(segment, index)
				val from = segment + text.length - text.trimStart().length
				val selector = Span(span.start + from, span.start + from + text.trim().length)
				open += Open(selector, text.trim().replace(Regex("\\s+"), " "))
			}
			'}' -> open.removeLastOrNull()?.let { rule ->
				val part = Part(PartKind.StyleRule, rule.name, Span(rule.selector.start, span.start + index + 1), rule.selector, rule.children)
				(open.lastOrNull()?.children ?: top) += part
			}
		}
		if (char == '{' || char == '}' || char == ';') segment = index + 1
	}
	return top
}

/** The names of the start tag of the element or component [name] at [span], and of its end tag. */
internal fun tagNames(content: String, span: Span, name: String): List<Span> {
	if (name.isEmpty() || !content.startsWith(name, span.start + 1)) return emptyList()
	val start = Span(span.start + 1, span.start + 1 + name.length)
	val end = content.lastIndexOf("</$name", span.end - 1)
	val closes = end >= start.end && content.indexOf('>', end) == span.end - 1 && content.substring(end + 2 + name.length, span.end - 1).isBlank()
	return if (closes) listOf(start, Span(end + 2, end + 2 + name.length)) else listOf(start)
}

private class Outliner(private val content: String) {
	fun parts(nodes: List<Node>): List<Part> = nodes.mapNotNull(::part)

	private fun code(code: Kotlin?) = code?.takeIf { it.span.end > it.span.start }?.let { Part(PartKind.Code, "", it.span) }

	/** The `@word (header)` that starts at the start of [span]. */
	private fun block(span: Span, children: List<Part>, kind: PartKind = PartKind.Block): Part {
		val brace = content.indexOf('{', span.start).let { if (it < 0 || it >= span.end) span.end else it }
		val line = content.indexOf('\n', span.start).let { if (it < 0) content.length else it }
		val end = minOf(brace, line, span.end)
		val head = content.substring(span.start, end).trim()
		return Part(kind, head, span, Span(span.start, span.start + head.length), children)
	}

	private fun part(node: Node): Part? = when (node) {
		is TextNode, is VariableNode -> null
		is CommentNode -> Part(PartKind.Comment, "comment", node.span)
		is ExprNode -> Part(PartKind.Code, "", node.span, children = listOfNotNull(code(node.expr)))
		is HtmlNode -> Part(PartKind.Code, "", node.span, children = listOfNotNull(code(node.expr)))
		is RenderNode -> Part(PartKind.Code, "", node.span, children = listOfNotNull(code(node.args)))
		is ElementNode -> {
			val tags = tagNames(content, node.span, node.tag)
			val classes = (node.attributes.firstOrNull { it.name == "class" } as? StaticAttr)?.value.orEmpty().split(' ').filter { it.isNotEmpty() }
			val id = (node.attributes.firstOrNull { it.name == "id" } as? StaticAttr)?.value
			val name = node.label + id?.let { "#$it" }.orEmpty() + classes.joinToString("") { ".$it" }
			val children = listOfNotNull(code(node.dynamic)) + node.attributes.map(::attribute) + parts(node.children)
			Part(PartKind.Element, name, node.span, tags.firstOrNull() ?: node.span, children, tags)
		}
		is ComponentNode -> {
			val tags = tagNames(content, node.span, node.name)
			val fills = node.fills.map { block(it.span, listOfNotNull(code(it.params)) + parts(it.children), PartKind.Fill) }
			val children = (node.attributes.map(::attribute) + parts(node.children) + fills).sortedBy { it.span.start }
			Part(PartKind.Component, node.name, node.span, tags.firstOrNull() ?: node.span, children, tags)
		}
		is IfNode -> block(node.span, node.branches.flatMap { listOfNotNull(code(it.condition)) + block(it.span, parts(it.children)) })
		is ForNode -> block(node.span, listOfNotNull(code(node.header), code(node.key)) + parts(node.children) + parts(node.empty))
		is KeyNode -> block(node.span, listOfNotNull(code(node.value)) + parts(node.children))
		is WhenNode -> block(
			node.span,
			listOfNotNull(code(node.subject)) + node.branches.map { block(it.span, listOfNotNull(code(it.condition)) + parts(it.children)) },
		)
		is AwaitNode -> block(
			node.span,
			listOfNotNull(code(node.header)) + parts(node.children) + parts(node.pending.orEmpty()) +
				listOfNotNull(node.catch?.let { block(it.span, parts(it.children)) }),
		)
		is TryNode -> block(node.span, parts(node.children) + listOfNotNull(node.catch?.let { block(it.span, parts(it.children)) }))
		is HeadNode -> Part(PartKind.Element, "head", node.span, Span(node.span.start + 1, node.span.start + 5), parts(node.children), tagNames(content, node.span, "head"))
		is ValNode -> {
			val at = content.indexOf(node.name, node.span.start + "@val".length)
			Part(PartKind.Value, node.name, node.span, Span(at, at + node.name.length), listOfNotNull(code(node.type), code(node.value)))
		}
		is FunNode -> {
			val at = content.indexOf(node.name, node.span.start + "@fun".length)
			val params = node.params.joinToString { "${it.name}: ${it.type.code}" }
			val children = node.params.flatMap { listOfNotNull(code(it.type), code(it.default)) } + parts(node.children)
			Part(PartKind.LocalMarkup, "${node.name}($params)", node.span, Span(at, at + node.name.length), children)
		}
	}

	private fun attribute(attribute: Attribute): Part {
		val code = when (attribute) {
			is StaticAttr, is RawAttr -> emptyList()
			is ExprAttr -> listOfNotNull(code(attribute.expr))
			is InterpolatedAttr -> attribute.parts.filterIsInstance<ValuePart.Expr>().mapNotNull { code(it.expr) }
			is ListAttr -> attribute.items.mapNotNull(::code)
			is SpreadAttr -> listOfNotNull(code(attribute.expr))
			is EventAttr -> listOfNotNull(code(attribute.params), code(attribute.body))
			is BindAttr -> listOfNotNull(code(attribute.target))
			is ThisAttr -> listOfNotNull(code(attribute.body))
			is StyleAttr -> attribute.entries.filterIsInstance<StyleEntry.Expr>().mapNotNull { code(it.expr) }
		}
		return Part(PartKind.Attribute, attribute.name, attribute.span, children = code)
	}
}
