package io.github.ayfri.lithe

import web.dom.Element
import web.events.Event

/** The attributes of a DOM element of the tag [tag], [created] is false for one adopted from the server HTML. */
internal class DomElementScope(val element: Element, private val tag: String, val created: Boolean) : ElementScope() {
	override fun attr(name: String, value: String?) {
		if (created) write(name, value)
	}

	override fun attr(name: String, value: () -> String?) {
		/** The last written value, so an update that changes nothing doesn't read the DOM. */
		var written: String? = null
		var first = true
		Effect {
			val next = value()
			when {
				!first -> if (next != written) write(name, next) else syncControl(name, next)
				/** A new element has no attribute to compare with or to remove. */
				created -> if (next != null) write(name, next)
				else -> update(name, next)
			}
			first = false
			written = next
		}
	}

	override fun attributes(values: SpreadValues.() -> Unit) {
		var previous: List<String>? = null
		Effect {
			val next = SpreadValues().apply(values)
			previous?.forEach { if (it !in next.names) element.removeAttribute(it) }
			/** `value` is written last, since the browser clamps it to the `min`, `max` and `step` the input has then. */
			var value = -1
			for (index in next.names.indices) if (next.names[index] == "value") value = index else update(next.names[index], next.values[index])
			if (value >= 0) update("value", next.values[value])
			previous = next.names
		}
	}

	/** One property write: `addEventListener` would need the listener kept around to remove it. */
	override fun on(type: String, listener: () -> Unit) {
		element.asDynamic()["on$type"] = listener
	}

	/** [write], unless the element already has the attribute value. */
	private fun update(name: String, value: String?) {
		if (value != null && element.getAttribute(name) == value) syncControl(name, value) else write(name, value)
	}

	private fun write(name: String, value: String?) {
		if (value == null) element.removeAttribute(name) else element.setAttribute(name, value)
		syncControl(name, value)
	}

	/** The `value`, `checked` and `selected` attributes are only defaults once the user touched a control, so the property follows them. */
	private fun syncControl(name: String, value: String?) {
		if (tag != "input" && tag != "option") return
		val control = element.unsafeCast<FormControl>()
		when {
			tag == "option" -> if (name == "selected") control.selected = value != null
			name == "value" -> if (control.type != "file" && control.value != value.orEmpty()) control.value = value.orEmpty()
			name == "checked" -> control.checked = value != null
		}
	}
}

internal val ElementScope.element get() = (this as DomElementScope).element

/**
 * Like [ElementScope.on], the listener receives the event, which is typed by [E]: `onEvent<MouseEvent>("click") { event -> x = event.clientX }`.
 * It assigns the `on<type>` property of the element, so a second call for the same type replaces the first one.
 *
 * @param type the name of the event, `"click"` for `onclick`.
 */
fun <E : Event> ElementScope.onEvent(type: String, listener: (E) -> Unit) {
	element.asDynamic()["on$type"] = listener
}

/**
 * [onEvent] for an event elements have no `on<type>` property for, a custom one or `focusout`. The listener stays as long as the element, and several can
 * listen to the same type: `addListener<FocusEvent>("focusout") { event -> save() }`.
 *
 * @param type the name of the event, as it is dispatched.
 */
fun <E : Event> ElementScope.addListener(type: String, listener: (E) -> Unit) {
	element.asDynamic().addEventListener(type, listener)
}
