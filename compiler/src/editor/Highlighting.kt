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
import io.github.ayfri.lithe.compiler.VariableNode
import io.github.ayfri.lithe.compiler.WhenNode
import io.github.ayfri.lithe.compiler.withChildren

/**
 * The semantic token types of the language server protocol Lithe uses, [protocolName] in its legend. HTML tags and attributes have none, so they keep the
 * colors of the editor's grammar: a semantic token paints over them, `type` in the plain text color in IntelliJ IDEA. A component renders like a function,
 * whose color sets it apart from a tag.
 */
enum class TokenType(val protocolName: String) {
	Keyword("keyword"), String("string"), Comment("comment"), Number("number"), Type("class"), Component("function"), Markup("function"),
	Annotation("decorator"),
}

/** One colored piece of a single line. */
data class Token(val span: Span, val type: TokenType)

private val KOTLIN = Regex(
	"(?<comment>//[^\\n]*|/\\*[\\s\\S]*?(?:\\*/|$))|" +
		"(?<string>\"\"\"[\\s\\S]*?(?:\"\"\"|$)|\"(?:\\\\.|[^\"\\\\\\n])*\"?|'(?:\\\\.|[^'\\\\\\n])*'?)|" +
		"(?<number>\\b\\d[\\d_]*(?:\\.\\d[\\d_]*)?(?:[eE][+-]?\\d+)?[fFLuU]*\\b)|(?<annotation>@[A-Za-z_]\\w*)|(?<word>[A-Za-z_]\\w*)",
)

private val KEYWORDS = (
	"as break class continue do else false for fun if in interface is null object package return super this throw true try typealias val var when while " +
		"by catch constructor finally get import init set where abstract companion const data enum final infix inline internal lateinit open operator " +
		"out override private protected public sealed suspend vararg prop"
	).split(' ').toSet()

private val BLOCK = Regex("(?<![\\w])@(?:if|else|for|when|key|await|pending|catch|html|raw|val|fun)\\b")

/** The tokens of [source], in order and without overlap. */
fun tokens(source: LitheSource): List<Token> {
	val content = source.content
	val found = ArrayList<Token>()
	fun add(start: Int, end: Int, type: TokenType) {
		/** A token of the protocol stays on its line. */
		var from = start
		while (from < end) {
			val line = content.indexOf('\n', from).let { if (it < 0 || it > end) end else it }
			if (line > from) found += Token(Span(from, line), type)
			from = line + 1
		}
	}

	fun kotlin(span: Span) {
		for (match in KOTLIN.findAll(content.substring(span.start, span.end))) {
			val groups = match.groups
			val type = when {
				groups["comment"] != null -> TokenType.Comment
				groups["string"] != null -> TokenType.String
				groups["number"] != null -> TokenType.Number
				groups["annotation"] != null -> TokenType.Annotation
				match.value in KEYWORDS -> TokenType.Keyword
				match.value.first().isUpperCase() -> TokenType.Type
				else -> continue
			}
			add(span.start + match.range.first, span.start + match.range.last + 1, type)
		}
	}

	fun kotlin(code: Kotlin?) {
		if (code != null) kotlin(code.span)
	}

	/** The name of a start tag and of its end tag. */
	fun tag(span: Span, name: String, type: TokenType) {
		if (name.isEmpty()) return
		if (content.startsWith(name, span.start + 1)) add(span.start + 1, span.start + 1 + name.length, type)
		val end = content.lastIndexOf("</$name", span.end - 1)
		if (end > span.start && content.indexOf('>', end) == span.end - 1) add(end + 2, end + 2 + name.length, type)
	}

	fun attribute(attribute: Attribute) {
		val name = attribute.name
		val start = attribute.span.start
		if ((attribute is ThisAttr || attribute is RawAttr) && content.startsWith(name, start)) add(start, start + name.length, TokenType.Keyword)
		when (attribute) {
			is StaticAttr -> Unit
			is ExprAttr -> kotlin(attribute.expr)
			is InterpolatedAttr -> attribute.parts.filterIsInstance<ValuePart.Expr>().forEach { kotlin(it.expr) }
			is ListAttr -> attribute.items.forEach(::kotlin)
			is SpreadAttr -> kotlin(attribute.expr)
			is EventAttr -> {
				kotlin(attribute.params)
				kotlin(attribute.body)
			}
			is BindAttr -> kotlin(attribute.target)
			is ThisAttr -> {
				kotlin(attribute.params)
				kotlin(attribute.body)
			}
			is StyleAttr -> attribute.entries.filterIsInstance<StyleEntry.Expr>().forEach { kotlin(it.expr) }
			is RawAttr -> Unit
		}
	}

	fun walk(nodes: List<Node>) {
		for (node in nodes) {
			when (node) {
				is ElementNode -> {
					kotlin(node.dynamic)
					node.attributes.forEach(::attribute)
				}
				is ComponentNode -> {
					tag(node.span, node.name, TokenType.Component)
					node.attributes.forEach(::attribute)
					node.fills.forEach {
						add(it.span.start, it.span.start + it.name.length + 1, TokenType.Markup)
						kotlin(it.params)
						walk(it.children)
					}
				}
				is VariableNode -> {
					tag(node.span, node.name, TokenType.Markup)
					node.attributes.forEach(::attribute)
				}
				is RenderNode -> {
					add(node.span.start, node.span.start + node.name.length + 1, TokenType.Markup)
					kotlin(node.args)
				}
				is CommentNode -> add(node.span.start, node.span.end, TokenType.Comment)
				is ExprNode -> kotlin(node.expr)
				is HtmlNode -> kotlin(node.expr)
				is IfNode -> node.branches.forEach { kotlin(it.condition) }
				is ForNode -> {
					kotlin(node.header)
					kotlin(node.key)
				}
				is KeyNode -> kotlin(node.value)
				is WhenNode -> {
					kotlin(node.subject)
					node.branches.forEach { kotlin(it.condition) }
				}
				is ValNode -> {
					kotlin(node.type)
					kotlin(node.value)
				}
				is FunNode -> node.params.forEach {
					kotlin(it.type)
					kotlin(it.default)
				}
				is AwaitNode -> kotlin(node.header)
				is HeadNode, is TextNode -> Unit
			}
			node.withChildren { it.also(::walk) }
		}
	}

	val file = parsed(source)
	walk(file.markup)
	file.imports.forEach { kotlin(it.code) }
	file.props.forEach { prop -> kotlin(prop.span) }
	file.script.forEach(::kotlin)
	for (match in BLOCK.findAll(content)) {
		if (!inRawBlock(content, match.range.first)) add(match.range.first, match.range.last + 1, TokenType.Keyword)
	}

	var end = 0
	return found.sortedWith(compareBy<Token> { it.span.start }.thenByDescending { it.span.end }).filter { token ->
		(token.span.start >= end).also { kept -> if (kept) end = token.span.end }
	}
}
