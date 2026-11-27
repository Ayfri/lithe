package io.github.ayfri.lithe.compiler

/**
 * How a list of nodes treats whitespace: [Block] trims its edges, [Container] also drops every whitespace-only text, [Inline] keeps one space at the
 * edges, [Preformatted] keeps everything.
 */
enum class WhitespaceContext { Block, Container, Inline, Preformatted }

private val ASCII_WHITESPACE = Regex("[ \\t\\n\\f]+")
private val PREFORMATTED = setOf("pre", "textarea", "script", "style")

/** Elements whose children are never inline content, so whitespace between them renders nothing, blocks inside them included. */
private val CONTAINERS = setOf("colgroup", "dl", "menu", "ol", "optgroup", "select", "table", "tbody", "tfoot", "thead", "tr", "ul")

/** Block-level elements: whitespace next to them is not rendered. */
private val BLOCK_ELEMENTS = setOf(
	"address", "article", "aside", "blockquote", "body", "caption", "col", "colgroup", "dd", "details", "dialog", "div", "dl", "dt", "fieldset", "figcaption",
	"figure", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6", "head", "header", "hgroup", "hr", "html", "li", "link", "main", "menu", "meta", "nav",
	"noscript", "ol", "optgroup", "option", "p", "pre", "script", "section", "select", "style", "summary", "table", "tbody", "td", "template", "tfoot", "th",
	"thead", "title", "tr", "ul",
)

/**
 * Collapses the whitespace of [nodes] like a browser renders it, so that the HTML written for the page is the shortest one that looks the same.
 * Only ASCII whitespace counts, a no-break space stays. Component tags count as inline.
 */
fun collapse(nodes: List<Node>, context: WhitespaceContext): List<Node> {
	/**
	 * `<head>`, `@fun` and the `<lithe:...>` tags render nothing where they are written, so the whitespace around them collapses as if they weren't there.
	 * Functions go first, the others last.
	 */
	val (silent, content) = nodes.partition { it is HeadNode || it is FunNode || it is GlobalNode }
	val (functions, last) = silent.partition { it is FunNode }
	val merged = mergeText(content)
	val result = ArrayList<Node>()
	for ((index, node) in merged.withIndex()) {
		if (node !is TextNode) {
			result += collapseChildren(node, context)
			continue
		}
		var value = if (context == WhitespaceContext.Preformatted) node.value else ASCII_WHITESPACE.replace(node.value, " ")
		if (context == WhitespaceContext.Block || context == WhitespaceContext.Container) {
			if (index == 0) value = value.trimStart(' ')
			if (index == merged.lastIndex) value = value.trimEnd(' ')
		}
		val besideBlock = isBlock(merged.getOrNull(index - 1)) || isBlock(merged.getOrNull(index + 1))
		val unrendered = context == WhitespaceContext.Container || context != WhitespaceContext.Preformatted && besideBlock
		if (unrendered && value == " ") value = ""
		if (value.isNotEmpty()) result += node.copy(value = value)
	}
	return functions.map { collapseChildren(it, context) } + result + last.map { node -> node.withChildren { collapse(it, WhitespaceContext.Container) } }
}

private fun isBlock(node: Node?) = node is ElementNode && node.tag in BLOCK_ELEMENTS

private fun mergeText(nodes: List<Node>) = buildList<Node> {
	for (node in nodes) {
		val last = lastOrNull()
		if (node is TextNode && last is TextNode) this[lastIndex] = TextNode(last.value + node.value, Span(last.span.start, node.span.end)) else add(node)
	}
}

private fun collapseChildren(node: Node, context: WhitespaceContext): Node {
	if (node !is ElementNode) {
		val inner = when {
			context == WhitespaceContext.Preformatted -> context
			context == WhitespaceContext.Container && node !is ComponentNode -> context
			else -> WhitespaceContext.Block
		}
		return node.withChildren { collapse(it, inner) }
	}
	val inner = when {
		context == WhitespaceContext.Preformatted || node.tag in PREFORMATTED -> WhitespaceContext.Preformatted
		node.tag in CONTAINERS -> WhitespaceContext.Container
		node.tag in BLOCK_ELEMENTS -> WhitespaceContext.Block
		else -> WhitespaceContext.Inline
	}
	val children = collapse(node.children, inner)
	/** The HTML parser drops the first newline after these start tags, so the content starts after it. */
	val first = children.firstOrNull()
	if ((node.tag == "pre" || node.tag == "textarea") && first is TextNode && first.value.startsWith('\n')) {
		return node.copy(children = listOfNotNull(first.copy(value = first.value.drop(1)).takeIf { it.value.isNotEmpty() }) + children.drop(1))
	}
	return node.copy(children = children)
}
