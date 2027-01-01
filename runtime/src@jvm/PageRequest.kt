package io.github.ayfri.lithe

/** What a server tells a page about the request it answers: the first value of a parameter of the URL and of a cookie, decoded, null when there is none. */
class PageRequest(val query: (name: String) -> String?, val cookie: (name: String) -> String?)

/**
 * What static rendering declares for `window.query(name, default)`: a state holding the value of the request, and [default] at build time. The compiler
 * writes the call.
 */
context(ui: Ui)
fun <T : Any> requestQuery(name: String, default: T): State<T> = requestQuery(name, default, { "$it" }, { textAs(it, default) })

context(ui: Ui)
fun <T> requestQuery(name: String, default: T, encode: (T) -> String, decode: (String) -> T?): State<T> =
	state(read((ui as HtmlUi).request?.query(name), decode) ?: default)

/** [requestQuery] for `document.cookie(name, default)`. */
context(ui: Ui)
fun <T : Any> requestCookie(name: String, default: T, days: Int = 0): State<T> = requestCookie(name, default, { "$it" }, { textAs(it, default) }, days)

context(ui: Ui)
fun <T> requestCookie(name: String, default: T, encode: (T) -> String, decode: (String) -> T?, days: Int = 0): State<T> =
	state(read((ui as HtmlUi).request?.cookie(name), decode) ?: default)

/** A text that makes [decode] throw counts as none, like in the browser, since anyone can write one in a URL. */
private fun <T> read(text: String?, decode: (String) -> T?): T? = runCatching { text?.let(decode) }.getOrNull()

/** [text] as a value of the type of [default], read like the browser does, null when it isn't one. */
@Suppress("UNCHECKED_CAST")
private fun <T : Any> textAs(text: String, default: T): T? = when (default) {
	is String -> text
	is Int -> text.toIntOrNull()
	is Double -> text.toDoubleOrNull()
	is Boolean -> text.toBooleanStrictOrNull()
	is Enum<*> -> default.declaringJavaClass.enumConstants.firstOrNull { it.name == text }
	else -> null
} as T?
