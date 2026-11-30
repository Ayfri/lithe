package io.github.ayfri.lithe

import web.events.Event
import web.events.EventTarget

/** The `AbortController` of each owner, which every listener it added shares. */
private val controllers = js("new WeakMap()")

/** The `AbortSignal` that ends with [owner], so that one `abort()` removes all the listeners it added instead of one `removeEventListener` each. */
private fun signalOf(owner: Scope): dynamic {
	var controller = controllers.get(owner)
	if (controller == undefined) {
		controller = js("new AbortController()")
		controllers.set(owner, controller)
		/** An owner that resets, like an effect before its next run, keeps adding listeners: they get a new controller. */
		owner.adopt {
			controllers.delete(owner)
			controller.abort()
		}
	}
	return controller.signal
}

/**
 * Listens to [type] on any event target until what is running goes, like [onDispose]. The functions of `io.github.ayfri.lithe.dom`, such as
 * `window.onkeydown { }`, cover the typed events of the window, the document and elements, this one takes the custom ones.
 */
fun <E : Event> EventTarget.addListener(type: String, listener: (E) -> Unit) {
	/** Outside of anything that can end, `onDispose` is the one that says so. */
	val owner = reactive.owner ?: return onDispose { }
	val options = js("({})")
	options.signal = signalOf(owner)
	asDynamic().addEventListener(type, listener, options)
}
