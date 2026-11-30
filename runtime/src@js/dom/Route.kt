package io.github.ayfri.lithe.dom

import io.github.ayfri.lithe.Effect
import io.github.ayfri.lithe.State
import io.github.ayfri.lithe.afterRender
import io.github.ayfri.lithe.onDispose
import io.github.ayfri.lithe.state
import js.objects.unsafeJso
import web.events.Event
import web.events.EventHandler
import web.events.EventType
import web.events.addEventHandler
import web.location.Location
import web.navigation.NavigateEvent
import web.navigation.NavigationCurrentEntryChangeEvent
import web.navigation.NavigationHistoryBehavior
import web.navigation.NavigationNavigateOptions
import web.navigation.NavigationType
import web.navigation.CURRENT_ENTRY_CHANGE
import web.navigation.NAVIGATE
import web.navigation.navigation
import web.navigation.push
import web.navigation.reload
import web.navigation.replace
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

/** Whether the browser has the Navigation API. `typeof` doesn't throw for a global that doesn't exist. */
private fun hasNavigation() = jsTypeOf(navigation) != "undefined"

/**
 * The routes of the browser: the path of the URL, followed through the Navigation API, which turns the links of the page into moves that keep it loaded.
 * Where the browser lacks it, a link loads its page as usual, so the host has to answer every route with the page of the app. A link to a file (a name
 * with an extension), a download, a form, a reload and a move to a hash are left to the browser.
 */
object BrowserRoute : RouteSource {
	override fun path(): String = window.location.pathname

	override fun listen(change: () -> Unit): () -> Unit {
		if (!hasNavigation()) return {}
		val intercept = navigation.addEventHandler(NavigateEvent.NAVIGATE, handler<NavigateEvent> { event ->
			if (event.canIntercept && !event.hashChange && event.downloadRequest == null && event.formData == null && event.navigationType != NavigationType.reload &&
				!isFile(event.destination.url)
			) event.intercept()
		})
		val moved = navigation.addEventHandler(NavigationCurrentEntryChangeEvent.CURRENT_ENTRY_CHANGE, handler<NavigationCurrentEntryChangeEvent> { change() })
		return {
			intercept()
			moved()
		}
	}

	override fun go(to: String, replace: Boolean) = navigate(to, replace)

	/** The wrapper types a handler by the targets of its event, which the Navigation API has no use for. */
	private fun <E : Event> handler(listener: (E) -> Unit) = listener.unsafeCast<EventHandler<E, web.navigation.Navigation, web.navigation.Navigation>>()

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
 * the browser copies it with `structuredClone`: a `String`, a `Boolean`, an `Int` or a `Double` come back as they were, and a Kotlin class, list or function
 * doesn't, since the copy keeps the fields and not the type. Read it back with [navigationState].
 */
fun navigate(to: String, replace: Boolean = false, state: Any? = null) {
	if (!hasNavigation()) {
		val location: Location = window.location
		if (replace) location.replace(to) else location.assign(to)
		return
	}
	navigation.navigate(to, unsafeJso<NavigationNavigateOptions> {
		history = if (replace) NavigationHistoryBehavior.replace else NavigationHistoryBehavior.push
		this.state = state.unsafeCast<JsAny?>()
	})
}

/** The state the current entry of the history was given by [navigate], a copy of it, or null when it has none: `navigationState<Int>()`. */
fun <T> navigationState(): T? = if (hasNavigation()) navigation.currentEntry?.getState().unsafeCast<T?>() else null
