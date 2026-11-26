package io.github.ayfri.lithe

private val VOID_ELEMENTS = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr")
private val RAW_TEXT_ELEMENTS = setOf("script", "style")
private val NEWLINE_DROPPING_ELEMENTS = setOf("pre", "textarea", "listing")
private const val FORBIDDEN_IN_NAMES = "\"'<>/="

/** Writes the HTML of a page into [out] as the components run. */
internal class HtmlUi(private val out: StringBuilder) : Ui() {
	/** The tag whose content is not escaped, inside `<script>` and `<style>`. */
	private var rawTag: String? = null

	override fun element(tag: String, attrs: ElementScope.() -> Unit, content: () -> Unit) = write(tag, attrs, content)

	override fun rawElement(tag: String, attrs: ElementScope.() -> Unit, html: () -> String) = write(tag, attrs) {
		val value = html()
		if (rawTag != null) checkRawText(value) else Unit
		out.append(value)
	}

	override fun text(value: String) {
		if (rawTag == null) out.appendEscaped(value, attribute = false)
		else {
			checkRawText(value)
			out.append(value)
		}
	}

	override fun text(value: () -> String) = text(value())

	override fun comment(text: String) {
		out.append("<!--").append(text).append("-->")
	}

	override fun staticHtml(html: String) {
		out.append(html)
	}

	override fun choose(branch: () -> Int, content: (Int) -> Unit) {
		val index = branch()
		if (index >= 0) content(index)
	}

	override fun <T> each(items: () -> List<T>, key: ((T) -> Any?)?, content: (() -> T) -> Unit) {
		for (item in items()) content { item }
	}

	private inline fun write(tag: String, attrs: ElementScope.() -> Unit, content: () -> Unit) {
		val attributes = HtmlElementScope().apply(attrs).values
		out.append('<').append(tag)
		for ((name, value) in attributes) {
			/** The names of a spread map can come from data, and any of these characters would end the name and start more markup. */
			require(name.isNotEmpty() && name.none { it <= ' ' || it in FORBIDDEN_IN_NAMES }) { "`$name` isn't an attribute name." }
			out.append(' ').append(name)
			if (value.isNotEmpty()) out.append("=\"").appendEscaped(value, attribute = true).append('"')
		}
		out.append('>')
		if (tag in VOID_ELEMENTS) return

		val start = out.length
		val outer = rawTag
		if (tag in RAW_TEXT_ELEMENTS) rawTag = tag
		content()
		rawTag = outer
		/** The parser drops one newline right after these start tags, so a content that starts with one needs a second. */
		if (tag in NEWLINE_DROPPING_ELEMENTS && out.length > start && out[start] == '\n') out.insert(start, '\n')
		out.append("</").append(tag).append('>')
	}

	private fun checkRawText(text: String) {
		require(!text.contains("</$rawTag", ignoreCase = true)) { "The content of <$rawTag> can't contain its own end tag." }
	}
}

private class HtmlElementScope : ElementScope() {
	val values = LinkedHashMap<String, String>()

	override fun attr(name: String, value: String?) {
		if (value == null) values.remove(name) else values[name] = value
	}

	override fun attr(name: String, value: () -> String?) = attr(name, value())

	override fun attributes(values: () -> Map<String, String?>) {
		this.values.clear()
		for ((name, value) in values()) if (value != null) this.values[name] = value
	}

	override fun on(type: String, listener: () -> Unit) {}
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
