package io.github.ayfri.lithe

/**
 * A rendered page, which [renderPage] returns: the [body] that `hydrate` adopts, and the elements of its `<head>` blocks, [head], for the head of the page.
 * [removeReplaced] takes out of a page template the head elements that [head] sets too, so a title is never there twice.
 */
class RenderedPage internal constructor(val body: String, val head: String, private val keys: Set<String>, private val ui: HtmlUi) {
	/** Whether the page holds an island, without which a page that hydrates islands only needs no script. One of [later] may be the first to. */
	val hasIslands get() = ui.hasIslands

	/** Whether the body has everything, and [later] nothing. */
	val isComplete get() = ui.later?.isEmpty != false

	/**
	 * The HTML to send at the end of the `<body>`, one part per `@await` whose `@pending` the [body] shows, which it replaces in the browser. Each one blocks
	 * until its value is there, so it is read once, after the page is sent.
	 */
	val later get() = ui.later?.parts.orEmpty()

	/**
	 * The page [template] with this page in it: [head] and [links] at the end of its `<head>`, without the elements of the template that [head] replaces,
	 * and [body] in place of `{{lithe.app}}`, which is only looked for after the head, whose elements can hold any text.
	 */
	fun document(template: String, links: String = ""): String {
		val page = removeReplaced(template)
		val end = page.indexOf("</head>", ignoreCase = true)
		require(end >= 0) { "The template of the page has no `</head>`" }
		return page.substring(0, end) + head + links + page.substring(end).replace("{{lithe.app}}", body)
	}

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
 *
 * Nothing subscribes to anything while it runs: every value is computed once with the state it reads at that moment, and `mount`, `effect` and listeners
 * don't run.
 *
 * ```kotlin
 * val page = renderPage { Counter() }
 * page.body // the HTML of the page
 * page.head // the elements of its `<head>` blocks, one per line
 * ```
 *
 * See [Rendering and hydration](https://lithe.ayfri.com/docs/sites/hydration#at-build-time).
 *
 * @param islands the components a page hydrates alone, by the name written in their marker.
 * @param request what the browser asked for, which the values kept in the URL and in cookies start from, null at build time.
 * @param onLaterFailure lets the page leave without the `@await`s that have a `@pending`, for [RenderedPage.later] to send, and is told what fails in them.
 * Null waits for everything.
 * @param content the page to render.
 * @return the body, and the elements of the `<head>` blocks.
 */
fun renderPage(
	islands: Map<String, (IslandProps) -> Unit> = emptyMap(),
	request: PageRequest? = null,
	onLaterFailure: ((Throwable) -> Unit)? = null,
	content: context(Ui) ServerPage.() -> Unit,
): RenderedPage = detached {
	val body = StringBuilder()
	val ui = HtmlUi(body, islands = islands, request = request, later = onLaterFailure?.let(::LaterParts))
	content(ui, ServerPage)
	val (keys, head) = ui.pageHead.result()
	RenderedPage(body.toString(), head, keys, ui)
}

/** Runs [block] without anything subscribing to what it reads. */
internal inline fun <T> detached(block: () -> T): T {
	val context = reactive
	val detached = context.detached
	context.detached = true
	try {
		return block()
	} finally {
		context.detached = detached
	}
}

/** The [RenderedPage.body] of [renderPage], for content without a `<head>` block: `renderToString { Counter() }`. */
fun renderToString(content: context(Ui) ServerPage.() -> Unit): String = renderPage(content = content).body

/** An element with its indentation and line break, which leave with it. */
private val TEMPLATE_ELEMENT = Regex(
	"[ \t]*(?:<!--.*?-->|<(script|style)\\b.*?</\\1\\s*>|<(title)\\b[^>]*>.*?</title\\s*>|<(meta|link)\\b(?:[^>\"']|\"[^\"]*\"|'[^']*')*>)" +
		"(?:[ \t]*\r?\n)?",
	setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
)
private val ATTRIBUTE = Regex("\\s([^\\s\"'<>/=]+)(?:\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'<>]+)))?")
