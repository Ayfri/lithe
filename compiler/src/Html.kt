package io.github.ayfri.lithe.compiler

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
	is ElementNode -> attributes.all { it is StaticAttr } && children.all { it.isStatic() }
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
		is TextNode -> if (tag in RAW_TEXT_ELEMENTS) {
			require(!child.value.contains("</$tag", ignoreCase = true)) { "The content of <$tag> can't contain its own end tag." }
			append(child.value)
		} else appendEscaped(child.value, attribute = false)
		is CommentNode -> append("<!--").append(child.text).append("-->")
		is ElementNode -> writeElement(child)
		else -> error("toHtml needs a static element")
	}
	/** The parser drops one newline right after these start tags, so a content that starts with one needs a second. */
	if (tag in NEWLINE_DROPPING_ELEMENTS && length > contentStart && this[contentStart] == '\n') insert(contentStart, '\n')
	append("</").append(tag).append('>')
}
