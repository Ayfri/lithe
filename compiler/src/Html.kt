package io.github.ayfri.lithe.compiler

/** The elements of the HTML standard, with the roots of SVG and MathML. A tag with one of these names is an element, whatever the component declares. */
internal val HTML_ELEMENTS = (
	"a abbr address area article aside audio b base bdi bdo blockquote body br button canvas caption cite code col colgroup data datalist dd del " +
		"details dfn dialog div dl dt em embed fieldset figcaption figure footer form h1 h2 h3 h4 h5 h6 head header hgroup hr html i iframe img input ins " +
		"kbd label legend li link main map mark math menu meta meter nav noscript object ol optgroup option output p picture pre progress q rp rt ruby s " +
		"samp script search section select selectedcontent slot small source span strong style sub summary sup svg table tbody td template textarea " +
		"tfoot th thead time title tr track u ul var video wbr"
	).split(' ').toSet()

/** The element sets of the runtime's HTML writer: the compiler writes static HTML that must equal what the runtime would print. */
internal val VOID_ELEMENTS = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr")
internal val RAW_TEXT_ELEMENTS = setOf("script", "style")
internal val NEWLINE_DROPPING_ELEMENTS = setOf("pre", "textarea", "listing")

/**
 * Appends [text] escaped for an HTML text node, or for a double-quoted attribute value when [attribute] is true.
 * Same bytes as the runtime's function: text escapes `&` and `<`, attributes `&` and `"`, and a carriage return is `&#13;` in both.
 */
fun StringBuilder.appendEscaped(text: String, attribute: Boolean): StringBuilder {
	for (char in text) when {
		char == '&' -> append("&amp;")
		char == '<' && !attribute -> append("&lt;")
		char == '"' && attribute -> append("&quot;")
		char == '\r' -> append("&#13;")
		else -> append(char)
	}
	return this
}

/** True when the node prints the same HTML on every composition: text, comments, and elements with plain attributes and static children. */
fun Node.isStatic(): Boolean = when (this) {
	is TextNode, is CommentNode -> true
	is ElementNode -> dynamic == null && attributes.all { it is StaticAttr } && children.all { it.isStatic() }
	else -> false
}

/** The HTML the runtime's writer prints for this element, it must be [isStatic]. */
fun ElementNode.toHtml(): String = buildString { writeElement(this@toHtml) }

private fun StringBuilder.writeElement(element: ElementNode) {
	val tag = element.tag
	val attributes = LinkedHashMap<String, String>()
	for (attribute in element.attributes) attributes[attribute.name] = (attribute as StaticAttr).value.orEmpty()
	append('<').append(tag)
	for ((name, value) in attributes) {
		append(' ').append(name)
		if (value.isNotEmpty()) append("=\"").appendEscaped(value, attribute = true).append('"')
	}
	append('>')
	if (tag in VOID_ELEMENTS) return

	val contentStart = length
	for (child in element.children) when (child) {
		/** The parser ends a raw text element at its end tag, so its text never holds one. */
		is TextNode -> if (tag in RAW_TEXT_ELEMENTS) append(child.value) else appendEscaped(child.value, attribute = false)
		is CommentNode -> append("<!--").append(child.text).append("-->")
		is ElementNode -> writeElement(child)
		else -> error("toHtml needs a static element")
	}
	/** The parser drops one newline right after these start tags, so a content that starts with one needs a second. */
	if (tag in NEWLINE_DROPPING_ELEMENTS && length > contentStart && this[contentStart] == '\n') insert(contentStart, '\n')
	append("</").append(tag).append('>')
}
