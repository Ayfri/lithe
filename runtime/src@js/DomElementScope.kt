package io.github.ayfri.lithe

import web.dom.Element
import web.events.Event

/** The attributes of a DOM element, [created] is false for one adopted from the server HTML. */
internal class DomElementScope(val element: Element, private val created: Boolean) : ElementScope() {
	override fun attr(name: String, value: String?) {
		if (created) element.setOrRemove(name, value)
	}

	override fun attr(name: String, value: () -> String?) {
		Effect { element.setOrRemove(name, value()) }
	}

	override fun attributes(values: () -> Map<String, String?>) {
		var previous = emptyMap<String, String?>()
		Effect {
			val next = values()
			for (name in previous.keys) if (name !in next) element.removeAttribute(name)
			for ((name, value) in next) element.setOrRemove(name, value)
			previous = next
		}
	}

	/** One property write: `addEventListener` would need the listener kept around to remove it. */
	override fun on(type: String, listener: () -> Unit) {
		element.asDynamic()["on$type"] = listener
	}
}

internal val ElementScope.element get() = (this as DomElementScope).element

/** Like [ElementScope.on], the listener receives the event: `onEvent<MouseEvent>("click") { event -> }`. */
fun <E : Event> ElementScope.onEvent(type: String, listener: (E) -> Unit) {
	element.asDynamic()["on$type"] = listener
}

private fun Element.setOrRemove(name: String, value: String?) {
	if (value == null) removeAttribute(name) else if (getAttribute(name) != value) setAttribute(name, value)
	/** The `value` and `checked` attributes are only defaults once the user touched a control, so the property follows them. */
	if (localName != "input") return
	val input = unsafeCast<FormControl>()
	when (name) {
		"value" -> if (input.type != "file" && input.value != value.orEmpty()) input.value = value.orEmpty()
		"checked" -> input.checked = value != null
	}
}
