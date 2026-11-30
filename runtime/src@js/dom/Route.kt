package io.github.ayfri.lithe.dom

import io.github.ayfri.lithe.Effect
import io.github.ayfri.lithe.State
import io.github.ayfri.lithe.afterRender
import io.github.ayfri.lithe.onDispose
import io.github.ayfri.lithe.state
import web.window.Window
import web.window.window

/**
 * Where the page is, as a router package tells it: [path] is what the routes match, [listen] calls [change] after each move and gives back what stops
 * it, and [go] moves to [to]. A package becomes the routing of a component with `window.route(source)`.
 */
interface RouteSource {
	fun path(): String

	fun listen(change: () -> Unit): () -> Unit

	fun go(to: String, replace: Boolean)
}

/**
 * The routes of the browser: the path of the URL, followed through the Navigation API, which turns the links of the page into moves that keep it loaded.
 * Where the browser lacks it, a link loads its page as usual, so the host has to answer every route with the page of the app. A link to a file (a name
 * with an extension), a download, a form, a reload and a move to a hash are left to the browser.
 */
object BrowserRoute : RouteSource {
	private val navigation: dynamic get() = window.asDynamic().navigation

	override fun path(): String = window.asDynamic().location.pathname.unsafeCast<String>()

	override fun listen(change: () -> Unit): () -> Unit {
		val navigation = navigation
		if (navigation == undefined) return {}
		val intercept: (dynamic) -> Unit = { event ->
			if (event.canIntercept == true && event.hashChange != true && event.downloadRequest == null && event.formData == null &&
				event.navigationType != "reload" && !isFile(event.destination.url.unsafeCast<String>())
			) event.intercept()
		}
		val moved: (dynamic) -> Unit = { change() }
		/** One `abort()` removes both listeners. */
		val controller = js("new AbortController()")
		val options = js("({})")
		options.signal = controller.signal
		navigation.addEventListener("navigate", intercept, options)
		navigation.addEventListener("currententrychange", moved, options)
		return { controller.abort() }
	}

	override fun go(to: String, replace: Boolean) = navigate(to, replace)

	/** Whether the last segment of the path of [url] has an extension. */
	private fun isFile(url: String): Boolean {
		val afterHost = url.substringAfter("://")
		val path = afterHost.substring(afterHost.indexOf('/').takeIf { it >= 0 } ?: afterHost.length).substringBefore('?').substringBefore('#')
		return '.' in path.substringAfterLast('/')
	}
}

/**
 * `var path by window.route()`: the path of the page, which the component follows. Writing it moves to that path. Static rendering takes it as `/`, and the
 * browser gives the real one once the page is hydrated. A router package is the [source] of a component that passes it.
 */
fun Window.route(source: RouteSource = BrowserRoute): State<String> {
	val value = state("/")
	afterRender { value.value = source.path() }
	onDispose(source.listen { value.value = source.path() })
	var first = true
	Effect(deferred = true) {
		val next = value.value
		if (!first && next != source.path()) source.go(next, replace = false)
		first = false
	}
	return value
}

/**
 * Moves to [to], keeping the page loaded where the browser has the Navigation API, and loading it otherwise. [state] is kept with the entry of the history,
 * the browser copies it with `structuredClone`, so it holds what that holds (numbers, texts, lists, `Date`s) and no function or Kotlin object. Read it back
 * with [navigationState].
 */
fun navigate(to: String, replace: Boolean = false, state: dynamic = undefined) {
	val navigation = window.asDynamic().navigation
	if (navigation == undefined) {
		val location = window.asDynamic().location
		if (replace) location.replace(to) else location.assign(to)
		return
	}
	val options = js("({})")
	options.history = if (replace) "replace" else "push"
	options.state = state
	navigation.navigate(to, options)
}

/** The state the current entry of the history was given by [navigate], a copy of it, or null when it has none. */
fun <T> navigationState(): T? = window.asDynamic().navigation?.currentEntry?.getState()?.unsafeCast<T>()
