package io.github.ayfri.lithe.dom

import js.objects.unsafeJso
import web.events.CustomEvent
import web.events.CustomEventInit
import web.events.EventTarget
import web.events.EventType

/**
 * Sends a custom event called [type], which the elements around this one hear too. It is for code that isn't Lithe's, such as a web component or a script
 * of the page: between components, a function prop is shorter and typed.
 *
 * ```html
 * <div onitem-picked { picked = it.detail.toString() }>
 * 	<button onclick { it.currentTarget.dispatch("item-picked", "b") }>Pick b</button>
 * </div>
 * ```
 *
 * See [Custom events](https://lithe.ayfri.com/docs/components/events#custom-events).
 *
 * @param type the name of the event, as `on` listens to it.
 * @param detail what the listeners read from `it.detail`. Code in JavaScript can read text, numbers, booleans and JavaScript objects.
 */
@OptIn(ExperimentalWasmJsInterop::class)
fun EventTarget.dispatch(type: String, detail: Any? = null) {
	dispatchEvent(CustomEvent(EventType(type), unsafeJso<CustomEventInit<JsAny?>> {
		bubbles = true
		this.detail = detail
	}))
}
