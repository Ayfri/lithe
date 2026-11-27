package io.github.ayfri.lithe

import web.events.Event
import web.events.EventTarget
import web.window.window

/** A listener of the window, the document or the body, for `<lithe:window>` and the like: it leaves with the component that added it. */
fun <E : Event> EventTarget.addListener(type: String, listener: (E) -> Unit) {
	val target = asDynamic()
	target.addEventListener(type, listener)
	onDispose { target.removeEventListener(type, listener) }
}

/** `<lithe:window innerWidth={::width}>`: [change] gets the width of the window, then each new one. */
fun bindInnerWidth(change: (Int) -> Unit) = followWindow("resize") { change(window.innerWidth) }

fun bindInnerHeight(change: (Int) -> Unit) = followWindow("resize") { change(window.innerHeight) }

/** `<lithe:window scrollX={::x}>`: [change] gets the position of the page, and writing the state that [value] reads scrolls to it. */
fun bindScrollX(value: () -> Double, change: (Double) -> Unit) = bindScroll(value, change, { window.scrollX }) { window.scrollTo(it, window.scrollY) }

fun bindScrollY(value: () -> Double, change: (Double) -> Unit) = bindScroll(value, change, { window.scrollY }) { window.scrollTo(window.scrollX, it) }

private fun bindScroll(value: () -> Double, change: (Double) -> Unit, position: () -> Double, scroll: (Double) -> Unit) {
	followWindow("scroll") { change(position()) }
	var first = true
	/** The first run comes once the state has the position of the page, which it must not move: the browser restores it on reload. */
	Effect(deferred = true) {
		val next = value()
		if (!first && next != position()) scroll(next)
		first = false
	}
}

/** [read] runs once the component is in the page, since static rendering knows no window, and again at each [event] of the window. */
private fun followWindow(event: String, read: () -> Unit) {
	window.addListener<Event>(event) { read() }
	afterRender(read)
}
