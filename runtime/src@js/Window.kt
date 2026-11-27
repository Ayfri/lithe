package io.github.ayfri.lithe

import web.events.Event
import web.events.EventTarget

/**
 * Listens to [type] on any event target until what is running goes, like [onDispose]. The functions of `io.github.ayfri.lithe.dom`, such as
 * `window.onkeydown { }`, cover the typed events of the window, the document and elements, this one takes the custom ones.
 */
fun <E : Event> EventTarget.addListener(type: String, listener: (E) -> Unit) {
	val target = asDynamic()
	target.addEventListener(type, listener)
	onDispose { target.removeEventListener(type, listener) }
}
