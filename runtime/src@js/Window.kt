package io.github.ayfri.lithe

import web.events.Event
import web.events.EventHandler
import web.events.EventTarget
import web.events.EventType
import web.events.addEventHandler

/**
 * Listens to [type] on any event target until what is running goes, like [onDispose]. The functions of `io.github.ayfri.lithe.dom`, such as
 * `window.onkeydown { }`, cover the typed events of the window, the document and elements, this one takes the custom ones.
 *
 * It works in the script of a component, `mount`, `effect` and `@mount`, and throws elsewhere, in an event handler for instance, where nothing would
 * remove the listener.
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
	/** The handler comes with the function that removes it, which wraps an `AbortController`. */
	onDispose(addEventHandler(EventType<E>(type), listener.unsafeCast<EventHandler<E, EventTarget, EventTarget>>()))
}
