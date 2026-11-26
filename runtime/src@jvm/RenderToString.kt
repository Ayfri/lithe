package io.github.ayfri.lithe

/**
 * Renders [content] to the HTML string the browser parses back into the DOM that `hydrate` adopts. The output has no whitespace, listeners or hydration
 * markers. Concurrent renders are independent.
 */
fun renderToString(content: context(Ui) () -> Unit): String {
	val context = reactive
	val detached = context.detached
	context.detached = true
	try {
		return buildString { content(HtmlUi(this)) }
	} finally {
		context.detached = detached
	}
}
