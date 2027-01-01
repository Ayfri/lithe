package io.github.ayfri.lithe.dom

import io.github.ayfri.lithe.Effect
import io.github.ayfri.lithe.State
import io.github.ayfri.lithe.afterRender
import io.github.ayfri.lithe.onDispose
import io.github.ayfri.lithe.state
import js.objects.unsafeJso
import js.promise.PromiseLike
import js.void.Void
import kotlin.js.Promise
import web.events.Event
import web.events.EventHandler
import web.events.EventType
import web.events.addEventHandler
import web.location.Location
import web.navigation.NavigateEvent
import web.navigation.NavigationCurrentEntryChangeEvent
import web.navigation.NavigationHistoryBehavior
import web.navigation.NavigationInterceptOptions
import web.navigation.NavigationNavigateOptions
import web.navigation.NavigationType
import web.navigation.CURRENT_ENTRY_CHANGE
import web.navigation.NAVIGATE
import web.navigation.auto
import web.navigation.navigation
import web.navigation.push
import web.navigation.reload
import web.navigation.replace
import web.navigation.traverse
import web.window.Window
import web.window.window

/**
 * Where the page is, as a router package tells it: [path] is what the routes match, [listen] calls [change] after each move and gives back what stops
 * it, and [go] moves to [to]. A package becomes the routing of a component with `window.route(source)`, which follows it like it follows the browser.
 * [BrowserRoute] is the one of the browser.
 *
 * See [A router of your own](https://lithe.ayfri.com/docs/sites/routing#a-router-of-your-own).
 */
interface RouteSource {
	/** The path of the current page, which the routes of the component match. */
	fun path(): String

	/** Starts calling [change] after each move of the page, and returns the function that stops it. */
	fun listen(change: () -> Unit): () -> Unit

	/**
	 * Moves to [to].
	 *
	 * @param to the path to go to.
	 * @param replace whether the move takes the place of the current entry of the history instead of adding one.
	 */
	fun go(to: String, replace: Boolean)
}

private external fun queueMicrotask(callback: () -> Unit)

private external fun setTimeout(callback: (Unit) -> Unit, milliseconds: Int)

/**
 * The move of the route under way, which the `@await`s that start during it tell of their load. A field of an object, since a top-level variable would be in
 * every page.
 */
internal object Moves {
	var current: Move? = null
}

/** An interface, so a page with `@await` and no route drops the code of [RouteMove], and one with a route and no `@await` the code of [load]. */
internal interface Move {
	/** Tells that a load started, and returns what to call once it is settled. */
	fun load(): () -> Unit
}

/**
 * A move the browser only ends, scrolling to its place and resetting the focus, once [settled] resolves, so it does both over what the loads show. A move
 * without `@await` ends at once.
 */
private class RouteMove(private val event: NavigateEvent) : Move {
	/** Resolves once every load of the move is settled, null while none started. */
	var settled: Promise<Unit>? = null
	private var pending = 0
	private var end: (Unit) -> Unit = {}

	override fun load(): () -> Unit {
		if (settled == null) {
			settled = Promise { resolve, _ ->
				end = resolve
				/** Three seconds at most, since a load may never end. */
				setTimeout(resolve, 3000)
			}
			/** A new place starts at its top at once, while an entry of the history and a hash wait for what they are in. */
			if (event.navigationType != NavigationType.traverse && window.location.hash.isEmpty()) {
				/** It throws once the move is over or aborted, when there is nothing left to scroll. */
				try {
					event.scroll()
				} catch (_: dynamic) {
				}
			}
		}
		pending++
		var over = false
		return {
			if (!over) {
				over = true
				pending--
				/** After the update that shows what was loaded, where the `@await`s in it start their own load. */
				queueMicrotask { if (pending == 0) end(Unit) }
			}
		}
	}
}

/** Whether the browser has the Navigation API. `typeof` doesn't throw for a global that doesn't exist. */
internal fun hasNavigation() = jsTypeOf(navigation) != "undefined"

/**
 * The routes of the browser: the path of the URL, followed through the Navigation API, which turns the links of the page into moves that keep it loaded.
 * Where the browser lacks it, a link loads its page as usual, so the host has to answer every route with the page of the app. A link to a file (a name
 * with an extension), a download, a form, a reload and a move to a hash are left to the browser. On the pages of a Ktor server, every move loads its page.
 */
object BrowserRoute : RouteSource {
	/**
	 * Set by `hydrateServerIslands` when a server renders each page of the site: nothing outside the islands would render after a move kept in the page. A
	 * field of this object, since a top-level variable would be in the client of every site.
	 */
	internal var serverPages = false

	override fun path(): String = window.location.pathname

	override fun listen(change: () -> Unit): () -> Unit {
		if (!hasNavigation()) return {}
		val moved = navigation.addEventHandler(NavigationCurrentEntryChangeEvent.CURRENT_ENTRY_CHANGE, handler<NavigationCurrentEntryChangeEvent> { change() })
		if (serverPages) return moved
		val intercept = navigation.addEventHandler(NavigateEvent.NAVIGATE, handler<NavigateEvent> { event ->
			/**
			 * A move within the document that isn't a traversal is `pushState` or `replaceState`, which the route follows without this: intercepting one would
			 * scroll to the top and take the focus. A GET form has no `formData`, so it is known by the element that started the move, where the browser tells
			 * it (Chrome 135, Firefox 147, Safari 26.2), and is moved within the page elsewhere.
			 */
			if (event.canIntercept && !event.hashChange && event.downloadRequest == null && event.formData == null && event.navigationType != NavigationType.reload &&
				!(event.destination.sameDocument && event.navigationType != NavigationType.traverse) &&
				event.sourceElement?.matches("form, button, input") != true && !isFile(event.destination.url)
			) event.intercept(unsafeJso<NavigationInterceptOptions> {
				handler = {
					val move = RouteMove(event)
					Moves.current = move
					/** A microtask later the route has shown its page, whose `@await`s told the move they load. */
					Promise.resolve(Unit).then { move.settled }.unsafeCast<PromiseLike<Void>>()
				}
			})
		})
		return {
			intercept()
			moved()
		}
	}

	override fun go(to: String, replace: Boolean) = navigate(to, replace)

	/**
	 * The wrapper types a handler by the targets of its event, which the Navigation API has no use for. Bound, so each call gives the browser a function of
	 * its own: it adds a function once, and the first component that leaves would remove it for the others.
	 */
	private fun <E : Event> handler(listener: (E) -> Unit) =
		listener.asDynamic().bind(null).unsafeCast<EventHandler<E, web.navigation.Navigation, web.navigation.Navigation>>()

	/** Whether the last segment of the path of [url] has an extension. */
	private fun isFile(url: String): Boolean {
		val afterHost = url.substringAfter("://")
		val path = afterHost.substring(afterHost.indexOf('/').takeIf { it >= 0 } ?: afterHost.length).substringBefore('?').substringBefore('#')
		return '.' in path.substringAfterLast('/')
	}
}

/**
 * `var path by window.route()`: the path of the page, which the component follows. Writing it moves to that path. Static rendering takes it as `/`, and the
 * browser gives the real one once the page is hydrated, so a component that reads it needs the browser. A router package is the [source] of a component that
 * passes it.
 *
 * It works in the script of a component, `mount`, `effect` and `@mount`, like the other page values, and throws elsewhere.
 *
 * ```html
 * <script kotlin>
 * 	import io.github.ayfri.lithe.matchRoute
 * 	import web.window.window
 *
 * 	var path by window.route()
 * </script>
 *
 * <a href="/">Home</a> <a href="/blog/hello">Post</a>
 * @if (val post = matchRoute("/blog/:slug", path)) {
 * 	<h1>Post {post["slug"]}</h1>
 * } @else {
 * 	<h1>Home</h1>
 * }
 * ```
 *
 * See [Routing](https://lithe.ayfri.com/docs/sites/routing) and [Page values](https://lithe.ayfri.com/docs/components/events#page-values).
 *
 * @param source where the page is, the browser by default.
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
 * Moves to [to], keeping the page loaded where the browser has the Navigation API and a component follows the route, and loading it otherwise, as on the
 * pages of a Ktor server. [state] is kept with the entry of the history,
 * the browser copies it with `structuredClone`: a `String`, a `Boolean`, an `Int` or a `Double` come back as they were, and a Kotlin class, list or function
 * doesn't, since the copy keeps the fields and not the type. Read it back with [navigationState].
 *
 * Links need no code, the Navigation API turns them into moves that keep the page loaded while a component follows `window.route()`. This is for a move from
 * a handler. Like a link, a move to the current URL replaces its entry of the history, unless it has a [state] to keep.
 *
 * ```kotlin
 * navigate("/blog/hello", replace = true, state = 3)
 * ```
 *
 * See [Moving](https://lithe.ayfri.com/docs/sites/routing#moving).
 *
 * @param to the path to go to.
 * @param replace whether the move takes the place of the current entry of the history instead of adding one.
 * @param state what the entry of the history keeps, read back by [navigationState].
 */
fun navigate(to: String, replace: Boolean = false, state: Any? = null) {
	if (!hasNavigation()) {
		val location: Location = window.location
		if (replace) location.replace(to) else location.assign(to)
		return
	}
	navigation.navigate(to, unsafeJso<NavigationNavigateOptions> {
		/** `auto` replaces the entry of a move to the current URL, however its path is encoded, as a link does. A state is kept in an entry of its own. */
		history = when {
			replace -> NavigationHistoryBehavior.replace
			state != null -> NavigationHistoryBehavior.push
			else -> NavigationHistoryBehavior.auto
		}
		this.state = state.unsafeCast<JsAny?>()
	})
}

/**
 * The state the current entry of the history was given by [navigate], a copy of it, or null when it has none: `navigationState<Int>()`. [T] is an
 * unchecked cast, so it has to be the type the copy comes back as, see [navigate].
 */
fun <T> navigationState(): T? = if (hasNavigation()) navigation.currentEntry?.getState().unsafeCast<T?>() else null
