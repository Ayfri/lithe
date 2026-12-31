package io.github.ayfri.lithe

import web.events.Event
import web.html.HTMLCollection
import web.html.HTMLDetailsElement
import web.html.HTMLInputElement
import web.html.HTMLOptionElement
import web.html.HTMLSelectElement

/**
 * A binding listens through `addEventListener`, not the `on<type>` property that an `@input` or `@change` of the same element sets. The compiler writes the
 * binding before the handler, so the handler runs with the state already holding the new value.
 */

/** `value={::name}`: the input or textarea shows [value], each input writes its text back through [change]. */
fun ElementScope.bindValue(value: () -> String, change: (String) -> Unit) {
	val control = element.unsafeCast<FormControl>()
	/**
	 * What the user typed in a server rendered control before the page hydrated is kept, writing the state over it would lose it. A created control
	 * has nothing typed, and a range or color input already shows the default of its type, which would replace the state.
	 */
	if (!(this as DomElementScope).created && control.value != control.defaultValue) change(control.value)
	/** A write with the same text would move the caret to the end. */
	Effect {
		val current = value()
		if (control.value != current) control.value = current
	}
	addListener<Event>("input") { change(control.value) }
}

/** `valueAsNumber={::name}`: the number or range input shows [value], each input writes its number back, `NaN` when the field is empty. */
fun ElementScope.bindNumber(value: () -> Double, change: (Double) -> Unit) {
	val control = element.unsafeCast<HTMLInputElement>()
	/** Like [bindValue], what the user typed in a server rendered input is kept. */
	if (!(this as DomElementScope).created && control.value != control.defaultValue) change(control.valueAsNumber)
	/** A write with the same number would move the caret: `1.` reads as 1, and must stay `1.`. */
	Effect {
		val current = value()
		val shown = control.valueAsNumber
		if (shown != current && !(shown.isNaN() && current.isNaN())) control.valueAsNumber = current
	}
	addListener<Event>("input") { change(control.valueAsNumber) }
}

/**
 * `value={::name}` on a `<select>`: the picked option is the one whose value is [value], each pick writes its value back. The options are built after the
 * select, so the first write waits for them. A list of options that changes later keeps the pick of the browser until the state changes.
 */
fun ElementScope.bindSelect(value: () -> String, change: (String) -> Unit) {
	val control = element.unsafeCast<HTMLSelectElement>()
	if (!(this as DomElementScope).created && pickedOne(control.options)) change(control.value)
	Effect(deferred = true) {
		val current = value()
		if (control.value != current) control.value = current
	}
	addListener<Event>("change") { change(control.value) }
}

/** `value={::names}` on a `<select multiple>`: the options whose value is in [values] are picked, each pick writes the values of the picked options back. */
fun ElementScope.bindSelectMany(values: () -> List<String>, change: (List<String>) -> Unit) {
	val control = element.unsafeCast<HTMLSelectElement>()
	fun read() = control.options.toList().filter { it.selected }.map { it.value }
	if (!(this as DomElementScope).created && control.options.toList().any { it.selected != it.defaultSelected }) change(read())
	Effect(deferred = true) {
		val current = values()
		for (option in control.options.toList()) option.selected = option.value in current
	}
	addListener<Event>("change") { change(read()) }
}

private fun <T : web.dom.Element> HTMLCollection<T>.toList() = (0 until length).map { item(it).known() }

/**
 * Whether the user picked an option of a server rendered select of one option. It shows its first option when the HTML marks none, so that one isn't a
 * pick. The ones the HTML marked are the defaults, and the first of them is the shown one.
 */
private fun pickedOne(options: HTMLCollection<HTMLOptionElement>): Boolean {
	val all = options.toList()
	val shown = all.indexOfFirst { it.defaultSelected }.takeIf { it >= 0 } ?: 0
	return all.withIndex().any { (index, option) -> option.selected != (index == shown) }
}

/** `group={::name}` on a radio: it is checked when [group] is its value, and writes its value there when it gets checked. */
fun ElementScope.bindRadio(group: () -> String, change: (String) -> Unit) {
	val control = element.unsafeCast<FormControl>()
	val created = (this as DomElementScope).created
	/** Only the radio the user checked tells the pick: the one the HTML checked lost it, and writing its value would undo the pick. */
	if (!created && control.checked && !control.defaultChecked) change(control.value)
	fun follow() {
		Effect { control.checked = group() == control.value }
	}
	/**
	 * A radio the server wrote is first written once every radio of the group read the pick, since checking one unchecks the others. A created one is
	 * written at once, so that the `mount` and `effect` blocks of the pass read it.
	 */
	if (created) follow() else afterRender { follow() }
	/** A radio only hears `change` when it gets checked, the others of its group follow the state. */
	addListener<Event>("change") { if (control.checked) change(control.value) }
}

/** `group={::names}` on a checkbox: it is checked when its value is in [group], and adds or removes it when it changes. */
fun ElementScope.bindCheckboxes(group: () -> List<String>, change: (List<String>) -> Unit) {
	val control = element.unsafeCast<FormControl>()
	fun update(checked: Boolean): List<String> = group().let { if (checked) it + control.value else it - control.value }
	if (!(this as DomElementScope).created && control.checked != control.defaultChecked) change(update(control.checked))
	Effect { control.checked = control.value in group() }
	addListener<Event>("change") { change(update(control.checked)) }
}

/** `open={::name}` on a `<details>`: it is open when [open] holds, and each toggle writes its state back. */
fun ElementScope.bindOpen(open: () -> Boolean, change: (Boolean) -> Unit) {
	val details = element.unsafeCast<HTMLDetailsElement>()
	Effect { details.open = open() }
	addListener<Event>("toggle") { change(details.open) }
}

/** `checked={::name}`: the checkbox shows [checked], each change writes its state back through [change]. */
fun ElementScope.bindChecked(checked: () -> Boolean, change: (Boolean) -> Unit) {
	val control = element.unsafeCast<FormControl>()
	/** Like [bindValue], a box the user clicked before the page hydrated keeps its state. */
	if (control.checked != control.defaultChecked) change(control.checked)
	Effect { control.checked = checked() }
	addListener<Event>("change") { change(control.checked) }
}
