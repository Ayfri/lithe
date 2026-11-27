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

/** `val width by window.innerWidth()`: the width of the window, which the component follows. Static rendering takes it as 0. */
fun Window.innerWidth(): Signal<Int> = followed(0, "resize") { innerWidth }

/** `val height by window.innerHeight()`, like [innerWidth]. */
fun Window.innerHeight(): Signal<Int> = followed(0, "resize") { innerHeight }

/** `var x by window.scrollX()`: the horizontal position of the page, writing it scrolls there. Static rendering takes it as 0. */
fun Window.scrollX(): State<Double> = scrolled({ scrollX }) { scrollTo(it, scrollY) }

/** `var y by window.scrollY()`, like [scrollX]. */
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
