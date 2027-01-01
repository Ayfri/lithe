package io.github.ayfri.lithe

import web.events.Event
import web.events.EventTarget

private external fun setTimeout(callback: () -> Unit)

/** The clock of `Event.timeStamp`. */
private external object performance {
	fun now(): Double
}

/**
 * Listens to [type] on any event target until what is running goes, like [onDispose]. The functions of `io.github.ayfri.lithe.dom`, such as
 * `window.onkeydown { }`, cover the typed events of the window, the document and elements, this one takes the custom ones.
 *
 * It works in the script of a component, `mount`, `effect` and `@mount`, and throws elsewhere, in an event handler for instance, where nothing would
 * remove the listener.
 *
 * A listener that a change of the state adds, such as one of a menu an `@if` shows, doesn't hear the event that made the change.
 *
 * ```kotlin
 * document.body.addListener<CustomEvent<*>>("item-picked") { picked++ }
 * ```
 *
 * See [Window, document and body](https://lithe.ayfri.com/docs/components/events#window-document-and-body).
 *
 * @param E the type of the event the listener receives.
 * @param type the name of the event, as it is dispatched.
 */
fun <E : Event> EventTarget.addListener(type: String, listener: (E) -> Unit) {
	/**
	 * The event that caused the update which adds this listener is still on its way up: a menu opened by a click would close at once. The clock is read
	 * here and not by every update, a fifth of the time of a small one.
	 */
	var since = if (updating) performance.now() else 0.0
	/**
	 * Once that event is through, every event is heard: the time of one of another document starts elsewhere, and one dispatched again keeps its first.
	 */
	if (since > 0) setTimeout { since = 0.0 }
	/** A function of its own for each call: the browser adds a function once, and the first component that leaves would remove it for the others. */
	val heard = { event: E -> if (event.asDynamic().timeStamp.unsafeCast<Double>() >= since) listener(event) }
	val target = asDynamic()
	target.addEventListener(type, heard)
	onDispose { target.removeEventListener(type, heard) }
}
