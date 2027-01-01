@file:OptIn(ExperimentalWasmJsInterop::class)

package io.github.ayfri.lithe.dom

import io.github.ayfri.lithe.Effect
import io.github.ayfri.lithe.State
import io.github.ayfri.lithe.addListener
import io.github.ayfri.lithe.afterRender
import io.github.ayfri.lithe.jsStartsWith
import io.github.ayfri.lithe.state
import js.objects.unsafeJso
import web.dom.Document
import web.events.Event
import web.events.EventType
import web.history.history
import web.navigation.NavigationUpdateCurrentEntryOptions
import web.navigation.navigation
import web.storage.Storage
import web.storage.StorageEvent
import web.url.URLSearchParams
import web.window.Window
import web.window.window

private external fun decodeURIComponent(text: String): String

private external fun encodeURIComponent(text: String): String

/** JavaScript reads the number, since the functions of Kotlin bring tables of digits into the client. */
private fun numberOf(text: String): Double? = js("Number(text)").unsafeCast<Double>().takeIf { text.isNotEmpty() && !it.isNaN() }

private fun intOf(text: String): Int? = numberOf(text)?.let { number -> number.toInt().takeIf { it.toDouble() == number } }

private fun booleanOf(text: String): Boolean? = if (text == "true") true else if (text == "false") false else null

/**
 * A state whose value is also kept as a text outside of the component. [follow] gives the function to call with that text, null when there is none, at the
 * start and after each change, and [put] keeps the text of a new value, which [encode] writes and [decode] reads back.
 *
 * A text that can't be read counts as none, and stays where it is until the value changes.
 */
private fun <T> keptValue(
	default: T,
	encode: (T) -> String,
	decode: (String) -> T?,
	put: (String) -> Unit,
	follow: (change: (String?) -> Unit) -> Unit,
): State<T> {
	val value = state(default)
	var text: String? = null
	/** The value [text] stands for: a value that differs from it was written by the component. */
	var kept = default
	follow { next ->
		if (next != text) {
			text = next
			kept = try {
				next?.let(decode)
			} catch (_: Throwable) {
				null
			} ?: default
			value.value = kept
		}
	}
	Effect(deferred = true) {
		val next = value.value
		if (next != kept) {
			kept = next
			val written = encode(next)
			text = written
			put(written)
		}
	}
	return value
}

/**
 * Calls [read] once the component is in the page, whose static HTML has the default. A page a server rendered already has the value of the request, so its
 * islands start from it.
 */
private fun whenKnown(read: () -> Unit) = if (BrowserRoute.serverPages) read() else afterRender(read)

/** Tells the other components of the page that the value kept as [key] changed, which the browser only tells other pages. */
private fun changed(key: String) = window.dispatchEvent(Event(EventType<Event>("lithe:$key")))

/**
 * `var search by window.query("q", "")`: a value kept in the URL, `?q=text`, so a link or a reload brings it back. The component follows it, through the back
 * button too. Writing it replaces the current entry of the history, and the [default] leaves the URL clean. Static rendering takes the default, and a Ktor
 * server the value of the request.
 *
 * ```html
 * <script kotlin>
 * 	import web.window.window
 *
 * 	var search by window.query("q", "")
 * 	var page by window.query("page", 1)
 * </script>
 *
 * <input value={::search} aria-label="Search">
 * <button onclick { page++ }>Page {page}</button>
 * ```
 *
 * A `String`, an `Int`, a `Double`, a `Boolean` and the constants of an enum need nothing more, other types take the two functions that write and read their
 * text. Like every page value, it works in the script of a component, `mount`, `effect` and `@mount`, and throws elsewhere.
 *
 * See [Kept values](https://lithe.ayfri.com/docs/components/state#kept-values).
 *
 * @param name the name of the parameter.
 * @param default the value without the parameter, or when its text can't be read.
 */
fun Window.query(name: String, default: String): State<String> = query(name, default, { it }, { it })

fun Window.query(name: String, default: Int): State<Int> = query(name, default, { "$it" }, { intOf(it) })

fun Window.query(name: String, default: Double): State<Double> = query(name, default, { "$it" }, { numberOf(it) })

fun Window.query(name: String, default: Boolean): State<Boolean> = query(name, default, { "$it" }, { booleanOf(it) })

inline fun <reified T : Enum<T>> Window.query(name: String, default: T): State<T> =
	query(name, default, { it.name }, { text -> enumValues<T>().firstOrNull { it.name == text } })

/**
 * `window.query` for a type of your own: [encode] writes the text of a value, and [decode] reads it, null when it can't.
 *
 * ```kotlin
 * var tags by window.query("tags", emptyList<String>(), { it.joinToString(",") }, { it.split(",") })
 * ```
 */
fun <T> Window.query(name: String, default: T, encode: (T) -> String, decode: (String) -> T?): State<T> = keptValue(
	default, encode, decode,
	{ text ->
		val params = URLSearchParams(location.search)
		if (text == encode(default)) params.delete(name) else params.set(name, text)
		val query = params.toString()
		val url = location.pathname + (if (query.isEmpty()) "" else "?$query") + location.hash
		/** The state `navigate` gave the entry, which `replaceState` drops. */
		val state = if (hasNavigation()) navigation.currentEntry?.getState() else null
		/** Safari throws past 100 calls in 10 seconds, as a slider can make: the value stays, and the next write puts it in the URL. */
		try {
			history.replaceState(history.state, "", url)
			if (state != null) navigation.updateCurrentEntry(unsafeJso<NavigationUpdateCurrentEntryOptions> { this.state = state })
		} catch (_: dynamic) {
		}
	},
) { change ->
	val read = { change(URLSearchParams(location.search).get(name)) }
	whenKnown(read)
	if (hasNavigation()) navigation.addListener<Event>("currententrychange") { read() } else addListener<Event>("popstate") { read() }
}

/**
 * `var theme by localStorage.item("theme", "dark")`: a value kept in the browser, which the component follows when another tab or another component changes
 * it. `sessionStorage` keeps it for the tab alone. Static rendering takes the [default].
 *
 * ```html
 * <script kotlin>
 * 	import web.storage.localStorage
 *
 * 	var theme by localStorage.item("theme", "dark")
 * </script>
 *
 * <select value={::theme} aria-label="Theme">...</select>
 * ```
 *
 * In a browser that refuses the storage, or when it is full, the value lasts as long as the page. In a `.kt` file, where a refused `localStorage` throws as it
 * is read, the caller handles it. The types are the ones of [query].
 *
 * See [Kept values](https://lithe.ayfri.com/docs/components/state#kept-values).
 *
 * @param key the key of the storage.
 * @param default the value while nothing is kept, or when its text can't be read.
 */
fun Storage?.item(key: String, default: String): State<String> = item(key, default, { it }, { it })

fun Storage?.item(key: String, default: Int): State<Int> = item(key, default, { "$it" }, { intOf(it) })

fun Storage?.item(key: String, default: Double): State<Double> = item(key, default, { "$it" }, { numberOf(it) })

fun Storage?.item(key: String, default: Boolean): State<Boolean> = item(key, default, { "$it" }, { booleanOf(it) })

inline fun <reified T : Enum<T>> Storage?.item(key: String, default: T): State<T> =
	item(key, default, { it.name }, { text -> enumValues<T>().firstOrNull { it.name == text } })

/** `localStorage.item` for a type of your own: [encode] writes the text of a value, and [decode] reads it, null when it can't. */
fun <T> Storage?.item(key: String, default: T, encode: (T) -> String, decode: (String) -> T?): State<T> = keptValue(
	default, encode, decode,
	{ text ->
		/** Full storage throws, and nobody is told: what they would read is the value before. */
		if (this != null) try {
			setItem(key, text)
			changed(key)
		} catch (_: dynamic) {
		}
	},
) { change ->
	val read = { change(this?.getItem(key)) }
	afterRender(read)
	window.addListener<Event>("lithe:$key") { read() }
	/** A `clear()` has no key. */
	window.addListener<StorageEvent>("storage") { if (it.key == null || it.key == key) read() }
}

/** The storage [get] reads, null in a browser that refuses it, where reading `localStorage` itself throws. The compiler writes the call. */
fun safeStorage(get: () -> Storage): Storage? = try {
	get()
} catch (_: dynamic) {
	null
}

/**
 * `var theme by document.cookie("theme", "dark")`: a value kept in a cookie of the whole site, which the browser also sends to the server. A Ktor server
 * renders the page with it, so nothing flashes, where a static page has the [default]. A cookie is for a few short values: each request carries them all.
 *
 * ```html
 * <script kotlin>
 * 	import web.dom.document
 *
 * 	var theme by document.cookie("theme", "dark")
 * </script>
 * ```
 *
 * The types are the ones of [query].
 *
 * See [Kept values](https://lithe.ayfri.com/docs/components/state#kept-values).
 *
 * @param name the name of the cookie.
 * @param default the value without the cookie, or when its text can't be read.
 * @param days how long the browser keeps it after the last write, 400 at most in Chrome and 7 in Safari.
 */
fun Document.cookie(name: String, default: String, days: Int = 365): State<String> = cookie(name, default, { it }, { it }, days)

fun Document.cookie(name: String, default: Int, days: Int = 365): State<Int> = cookie(name, default, { "$it" }, { intOf(it) }, days)

fun Document.cookie(name: String, default: Double, days: Int = 365): State<Double> = cookie(name, default, { "$it" }, { numberOf(it) }, days)

fun Document.cookie(name: String, default: Boolean, days: Int = 365): State<Boolean> =
	cookie(name, default, { "$it" }, { booleanOf(it) }, days)

inline fun <reified T : Enum<T>> Document.cookie(name: String, default: T, days: Int = 365): State<T> =
	cookie(name, default, { it.name }, { text -> enumValues<T>().firstOrNull { it.name == text } }, days)

/** `document.cookie` for a type of your own: [encode] writes the text of a value, and [decode] reads it, null when it can't. */
fun <T> Document.cookie(name: String, default: T, encode: (T) -> String, decode: (String) -> T?, days: Int = 365): State<T> = keptValue(
	default, { encodeURIComponent(encode(it)) }, { decode(decodeURIComponent(it)) },
	{ text ->
		cookie = "${encodeURIComponent(name)}=$text; path=/; max-age=${days * 86_400}; samesite=lax"
		/** A browser that refuses the cookie says nothing, and the others would go back to the default. */
		if (cookieText(name) == text) changed(name)
	},
) { change ->
	val read = { change(cookieText(name)) }
	whenKnown(read)
	window.addListener<Event>("lithe:$name") { read() }
}

/** What the cookie [name] holds, still encoded. */
private fun Document.cookieText(name: String): String? {
	val start = "${encodeURIComponent(name)}="
	for (entry in cookie.asDynamic().split("; ").unsafeCast<Array<String>>()) if (entry.jsStartsWith(start, 0)) return entry.asDynamic().slice(start.length).unsafeCast<String>()
	return null
}
