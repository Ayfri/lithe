package io.github.ayfri.lithe.dom

import io.github.ayfri.lithe.Effect
import io.github.ayfri.lithe.Signal
import io.github.ayfri.lithe.State
import io.github.ayfri.lithe.addListener
import io.github.ayfri.lithe.afterRender
import io.github.ayfri.lithe.state
import web.events.Event
import web.events.EventTarget
import web.window.Window

/**
 * `val width by window.innerWidth()`: the width of the window in pixels, which the component follows. Static rendering takes it as 0, and the page takes the
 * real value once the component is in it. Without the `()`, `window.innerWidth` reads it once.
 *
 * Like every page value, it works in the script of a component, `mount`, `effect` and `@mount`, and throws elsewhere.
 *
 * ```html
 * <script kotlin>
 * 	import web.window.window
 *
 * 	val width by window.innerWidth()
 * </script>
 *
 * <p>{width} px wide</p>
 * ```
 *
 * See [Page values](https://lithe.ayfri.com/docs/components/events#page-values).
 */
fun Window.innerWidth(): Signal<Int> = followed(0, "resize") { innerWidth }

/** `val height by window.innerHeight()`: the height of the window in pixels, like [innerWidth]. */
fun Window.innerHeight(): Signal<Int> = followed(0, "resize") { innerHeight }

/**
 * `var x by window.scrollX()`: the horizontal position of the page, which the component follows. Writing it scrolls the page there, except on its first run,
 * because the browser restores the position on reload. Static rendering takes it as 0.0. `{::x}` binds it.
 *
 * ```html
 * <script kotlin>
 * 	var scroll by window.scrollY()
 * </script>
 *
 * <button onclick { scroll = 0.0 }>Back to top, from {scroll}</button>
 * ```
 *
 * See [Page values](https://lithe.ayfri.com/docs/components/events#page-values).
 */
fun Window.scrollX(): State<Double> = scrolled({ scrollX }) { scrollTo(it, scrollY) }

/** `var y by window.scrollY()`: the vertical position of the page, like [scrollX]. */
fun Window.scrollY(): State<Double> = scrolled({ scrollY }) { scrollTo(scrollX, it) }

private fun Window.scrolled(position: Window.() -> Double, scroll: Window.(Double) -> Unit): State<Double> {
	val value = followed(0.0, "scroll") { position() }
	var first = true
	/** The first run comes once the state has the position of the page, which it must not move: the browser restores it on reload. */
	Effect(deferred = true) {
		val next = value.value
		if (!first && next != position()) scroll(next)
		first = false
	}
	return value
}

/** [read] runs once the component is in the page, since static rendering knows no page, and again at each of the [events]. */
internal fun <C : EventTarget, T> C.followed(initial: T, vararg events: String, read: C.() -> T): State<T> {
	val value = state(initial)
	for (event in events) addListener<Event>(event) { value.value = read() }
	afterRender { value.value = read() }
	return value
}
