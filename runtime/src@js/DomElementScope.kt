package io.github.ayfri.lithe

import web.dom.Element
import web.events.Event

/** The attributes of a DOM element of the tag [tag], [created] is false for one adopted from the server HTML. */
internal class DomElementScope(val element: Element, private val tag: String, val created: Boolean) : ElementScope() {
	/** Whether a `value` attribute of the markup drives the control. A binding writes none: the one in the server HTML is only what it started with. */
	private var drivesValue = false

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
				/** Only a value that changes is written, so what the user typed or checked in a control stays until it does. */
				!first -> if (next != written) write(name, next)
				/** A new element has no attribute to compare with or to remove. */
				created -> if (next != null) write(name, next)
				else -> update(name, next)
			}
			first = false
			written = next
		}
	}

	override fun attributes(values: SpreadValues.() -> Unit) {
		var previous: SpreadValues? = null
		/**
		 * The value the spread gives a select, written once its options are built. Its effect is outside of the spread one, whose next run would dispose it
		 * before it ran.
		 */
		val picked = if (tag == "select") state<String?>(null) else null
		if (picked != null) Effect(deferred = true) { picked.value?.let { element.asDynamic().value = it } }
		Effect {
			val before = previous
			val next = SpreadValues().apply(values)
			/** Like [attr], a name that keeps its value isn't written. */
			fun change(name: String, value: String?) {
				if (before != null && before[name] == value) return
				/**
				 * A textarea and a select have no `value` attribute, the server wrote their text and their picked option: only the property is written. A first
				 * null leaves what the server wrote.
				 */
				if (name != "value" || (tag != "textarea" && picked == null)) update(name, value)
				else if (before != null || value != null) {
					if (picked != null) picked.value = value.orEmpty() else element.asDynamic().value = value.orEmpty()
				}
			}
			before?.names?.forEach { if (it !in next.names) change(it, null) }
			/** `value` is written last, since the browser clamps it to the `min`, `max` and `step` the input has then. */
			var value = -1
			for (index in next.names.indices) if (next.names[index] == "value") value = index else change(next.names[index], next.values[index])
			if (value >= 0) change("value", next.values[value])
			previous = next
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
		if (value != null) element.setAttribute(name, value)
		syncControl(name, value)
		/** Removed after the property is written, which sets the attribute itself on a checkbox or radio. */
		if (value == null) element.removeAttribute(name)
	}

	/**
	 * The `value`, `checked` and `selected` attributes are only defaults once the user touched a control, so the property follows them. `muted` is read
	 * only when the parser builds the video or audio, so its property follows it too.
	 */
	private fun syncControl(name: String, value: String?) {
		if (name == "muted") element.asDynamic().muted = value != null
		if (tag != "input" && tag != "option") return
		val control = element.unsafeCast<FormControl>()
		when {
			tag == "option" -> if (name == "selected") control.selected = value != null
			name == "value" -> {
				drivesValue = true
				if (control.type != "file" && control.value != value.orEmpty()) control.value = value.orEmpty()
			}
			name == "checked" -> control.checked = value != null
			/** A range clamped the value to the bounds it had, so it gets the attribute again with the new ones. */
			drivesValue && control.type == "range" && (name == "min" || name == "max" || name == "step") ->
				element.getAttribute("value")?.let { control.value = it }
		}
	}
}

internal val ElementScope.element get() = unsafeCast<DomElementScope>().element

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
