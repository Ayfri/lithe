package io.github.ayfri.lithe

import web.events.Event
import web.html.HTMLCollection
import web.html.HTMLDetailsElement
import web.html.HTMLInputElement
import web.html.HTMLSelectElement

/**
 * A binding listens through `addEventListener`, not the `on<type>` property that an `oninput` or `onchange` of the same element sets. The compiler writes the
 * binding before the handler, so the handler runs with the state already holding the new value.
 */

private external fun setTimeout(callback: () -> Unit)

/**
 * Reads the control again at each [type] event, and once its form was reset, which fires none. The form tells it in the capture phase, before the
 * handlers of the app. The control acts after the dispatch, once a handler had the chance to cancel the reset and the browser gave the controls their
 * defaults: when a handler changed its [state] it gets that again through [show], otherwise it is read.
 */
private fun ElementScope.listen(type: String, state: () -> Any?, show: () -> Unit, read: () -> Unit) {
	addListener<Event>(type) { read() }
	afterRender {
		val form = element.asDynamic().form
		if (form == null) return@afterRender
		val reset = { event: Event ->
			val before = state()
			setTimeout {
				val changed = state() != before
				/** Later, since a control that is read changes the state the other ones of its group compare. */
				setTimeout { if (!event.defaultPrevented) if (changed) show() else read() }
			}
		}
		form.addEventListener("reset", reset, true)
		onDispose { form.removeEventListener("reset", reset, true) }
	}
}

/** `value={::name}`: the input or textarea shows [value], each input writes its text back through [change]. */
fun ElementScope.bindValue(value: () -> String, change: (String) -> Unit) {
	val control = element.unsafeCast<FormControl>()
	/**
	 * What the user typed in a server rendered control before the page hydrated is kept, writing the state over it would lose it. A created control
	 * has nothing typed, and a range or color input already shows the default of its type, which would replace the state.
	 */
	if (!unsafeCast<DomElementScope>().created && control.value != control.defaultValue) change(control.value)
	/** While an input method composes text, a write would add what it composes to what it already put there, `n`, `ni`, `nih` giving `nninih`. */
	var composing = false
	/** A write with the same text would move the caret to the end. */
	val show = {
		val current = value()
		if (!composing && control.value != current) control.value = current
	}
	Effect(show)
	addListener<Event>("compositionstart") { composing = true }
	addListener<Event>("compositionend") {
		composing = false
		/** Later, so that an `input` sent after this event is read before the state shows. */
		setTimeout(show)
	}
	listen("input", value, show) { change(control.value) }
}

/** `valueAsNumber={::name}`: the number or range input shows [value], each input writes its number back, `NaN` when the field is empty. */
fun ElementScope.bindNumber(value: () -> Double, change: (Double) -> Unit) {
	val control = element.unsafeCast<HTMLInputElement>()
	/** Like [bindValue], what the user typed in a server rendered input is kept. */
	if (!unsafeCast<DomElementScope>().created && control.value != control.defaultValue) change(control.valueAsNumber)
	/** A write with the same number would move the caret: `1.` reads as 1, and must stay `1.`. */
	val show = {
		val current = value()
		val shown = control.valueAsNumber
		if (shown != current && !(shown.isNaN() && current.isNaN())) control.valueAsNumber = current
	}
	Effect(show)
	listen("input", value, show) { change(control.valueAsNumber) }
}

/**
 * `value={::name}` on a `<select>`: the picked option is the one whose value is [value], each pick writes its value back. The options are built after the
 * select, so the first write waits for them, and options that change or arrive later show [value] again. While none holds it, none is picked.
 */
fun ElementScope.bindSelect(value: () -> String, change: (String) -> Unit) {
	val control = element.unsafeCast<HTMLSelectElement>()
	/**
	 * A clone shows what the HTML alone picks: its marked option, else the first one that isn't disabled, none in a list box. Anything else is the pick of
	 * the user.
	 */
	if (!unsafeCast<DomElementScope>().created && control.selectedIndex != control.cloneNode(true).unsafeCast<HTMLSelectElement>().selectedIndex) {
		change(control.value)
	}
	val show = {
		val current = value()
		if (control.value != current) control.value = current
	}
	Effect(deferred = true, show)
	followOptions(control, show)
	/** `input` comes first: after a handler of it that changes the options, the state would show again over a pick `change` hasn't read yet. */
	listen("input", value, show) { change(control.value) }
}

/** `value={::names}` on a `<select multiple>`: the options whose value is in [values] are picked, each pick writes the values of the picked options back. */
fun ElementScope.bindSelectMany(values: () -> List<String>, change: (List<String>) -> Unit) {
	val control = element.unsafeCast<HTMLSelectElement>()
	fun read() = control.options.toList().filter { it.selected }.map { it.value }
	if (!unsafeCast<DomElementScope>().created && control.options.toList().any { it.selected != it.defaultSelected }) change(read())
	val show = {
		val current = values()
		for (option in control.options.toList()) option.selected = option.value in current
	}
	Effect(deferred = true, show)
	followOptions(control, show)
	listen("input", values, show) { change(read()) }
}

/**
 * The browser picks on its own when options come, go or get another value, which the text is for one without a `value` attribute. [show] then picks
 * what the state holds again. It writes properties only, which the observer doesn't see.
 */
private fun ElementScope.followOptions(control: HTMLSelectElement, show: () -> Unit) {
	val observer: dynamic = js("new MutationObserver(show)")
	observer.observe(control, js("({ childList: true, subtree: true, characterData: true, attributeFilter: ['value'] })"))
	onDispose { observer.disconnect() }
}

private fun <T : web.dom.Element> HTMLCollection<T>.toList() = (0 until length).map { item(it).known() }

/** `group={::name}` on a radio: it is checked when [group] is its value, and writes its value there when it gets checked. */
fun ElementScope.bindRadio(group: () -> String, change: (String) -> Unit) {
	val control = element.unsafeCast<FormControl>()
	val created = unsafeCast<DomElementScope>().created
	/** Only the radio the user checked tells the pick: the one the HTML checked lost it, and writing its value would undo the pick. */
	if (!created && control.checked && !control.defaultChecked) change(control.value)
	val show = { control.checked = group() == control.value }
	/**
	 * A radio the server wrote is first written once every radio of the group read the pick, since checking one unchecks the others. A created one is
	 * written at once, so that the `mount` and `effect` blocks of the pass read it.
	 */
	if (created) Effect(show) else afterRender { Effect(show) }
	/** A radio only hears `change` when it gets checked, the others of its group follow the state. */
	listen("change", group, show) {
		if (control.checked) change(control.value)
		/** A reset can leave none checked, which the state can't hold: its pick shows again once every radio was read. */
		else setTimeout(show)
	}
}

/** `group={::names}` on a checkbox: it is checked when its value is in [group], and adds or removes it when it changes. */
fun ElementScope.bindCheckboxes(group: () -> List<String>, change: (List<String>) -> Unit) {
	val control = element.unsafeCast<FormControl>()
	/** A reset reads every box, the ones it didn't change too, which the list must not take twice. */
	fun read() {
		val values = group()
		val value = control.value
		if (control.checked != value in values) change(if (control.checked) values + value else values - value)
	}
	if (!unsafeCast<DomElementScope>().created && control.checked != control.defaultChecked) read()
	val show = { control.checked = control.value in group() }
	Effect(show)
	listen("change", group, show) { read() }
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
	val show = { control.checked = checked() }
	Effect(show)
	listen("change", checked, show) { change(control.checked) }
}
