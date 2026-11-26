package io.github.ayfri.lithe

/**
 * Escapes text for an HTML text node or a double-quoted attribute value, shared by the JVM static renderer and the JS hydration checks.
 *
 * ```kotlin
 * escapeHtml("<a href=\"x\">") // "&lt;a href=&quot;x&quot;&gt;"
 * ```
 */
fun escapeHtml(text: String): String = buildString(text.length) {
	for (char in text) when (char) {
		'&' -> append("&amp;")
		'<' -> append("&lt;")
		'>' -> append("&gt;")
		'"' -> append("&quot;")
		else -> append(char)
	}
}
