package io.github.ayfri.lithe

/** A rendered page: the [body] that `hydrate` adopts, and the elements of its `<head>` blocks, [head], for the head of the page. */
class RenderedPage internal constructor(val body: String, val head: String, private val keys: Set<String>) {
	/** The HTML [template] of the page without the elements of its head that [head] replaces. */
	fun removeReplaced(template: String): String {
		val end = template.indexOf("</head>", ignoreCase = true)
		if (end < 0 || keys.isEmpty()) return template
		val kept = TEMPLATE_ELEMENT.replace(template.substring(0, end)) { match ->
			/** Comments, scripts and styles are matched so that nothing inside them is. */
			val tag = match.groupValues[2].ifEmpty { match.groupValues[3] }.lowercase()
			val attributes = ATTRIBUTE.findAll(match.value).associate { attribute ->
				attribute.groupValues[1].lowercase() to attribute.groupValues.drop(2).firstOrNull { it.isNotEmpty() }.orEmpty()
			}
			if (tag.isNotEmpty() && headKey(tag, attributes::get) in keys) "" else match.value
		}
		return kept + template.substring(end)
	}
}

/**
 * Renders [content] to the HTML the browser parses back into the DOM that `hydrate` adopts. The output has no whitespace or listeners, and no hydration
 * marker except for the components of [islands], keyed by name, which `hydrateIslands` adopts one by one. Concurrent renders are independent.
 */
fun renderPage(islands: Map<String, (IslandProps) -> Unit> = emptyMap(), content: context(Ui) () -> Unit): RenderedPage {
	val context = reactive
	val detached = context.detached
	context.detached = true
	try {
		val body = StringBuilder()
		val ui = HtmlUi(body, islands = islands)
		content(ui)
		val (keys, head) = ui.pageHead.result()
		return RenderedPage(body.toString(), head, keys)
	} finally {
		context.detached = detached
	}
}

/** The body of [renderPage], for content without `<head>` block. */
fun renderToString(content: context(Ui) () -> Unit): String = renderPage(content = content).body

/** An element with its indentation and line break, which leave with it. */
private val TEMPLATE_ELEMENT = Regex(
	"[ \t]*(?:<!--.*?-->|<(script|style)\\b.*?</\\1\\s*>|<(title)\\b[^>]*>.*?</title\\s*>|<(meta|link)\\b(?:[^>\"']|\"[^\"]*\"|'[^']*')*>)" +
		"(?:[ \t]*\r?\n)?",
	setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
)
private val ATTRIBUTE = Regex("\\s([^\\s\"'<>/=]+)(?:\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'<>]+)))?")
