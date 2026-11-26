package io.github.ayfri.lithe

internal sealed interface HtmlNode {
	fun writeTo(out: StringBuilder)
}

internal class HtmlElement(val tag: String) : HtmlNode {
	val attributes = LinkedHashMap<String, String>()
	val children = ArrayList<HtmlNode>()

	override fun writeTo(out: StringBuilder) {
		out.append('<').append(tag)
		for ((name, value) in attributes) {
			out.append(' ').append(name)
			if (value.isNotEmpty()) out.append("=\"").appendEscaped(value, attribute = true).append('"')
		}
		out.append('>')
		if (tag in VOID_ELEMENTS) return

		val contentStart = out.length
		val raw = tag in RAW_TEXT_ELEMENTS
		for (child in children) {
			if (raw && child is HtmlText) {
				require(!child.data.contains("</$tag", ignoreCase = true)) { "The content of <$tag> can't contain its own end tag." }
				out.append(child.data)
			} else child.writeTo(out)
		}
		/** The parser drops one newline right after these start tags, so a content that starts with one needs a second. */
		if (tag in NEWLINE_DROPPING_ELEMENTS && out.length > contentStart && out[contentStart] == '\n') out.insert(contentStart, '\n')
		out.append("</").append(tag).append('>')
	}

	private companion object {
		val VOID_ELEMENTS = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr")
		val RAW_TEXT_ELEMENTS = setOf("script", "style")
		val NEWLINE_DROPPING_ELEMENTS = setOf("pre", "textarea", "listing")
	}
}

internal class HtmlText(var data: String) : HtmlNode {
	override fun writeTo(out: StringBuilder) {
		out.appendEscaped(data, attribute = false)
	}
}

internal class HtmlStatic(val html: String) : HtmlNode {
	override fun writeTo(out: StringBuilder) {
		out.append(html)
	}
}

/**
 * Appends [text] escaped for an HTML text node, or for a double-quoted attribute value when [attribute] is true.
 *
 * Text escapes only `&` and `<`, attribute values only `&` and `"`: the shortest output that parses back to the same string.
 * A carriage return is written `&#13;` in both, since the parser turns a literal `\r\n` or `\r` into `\n`.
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
