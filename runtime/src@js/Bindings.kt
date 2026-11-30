package io.github.ayfri.lithe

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
	on("input") { change(control.value) }
}

/** `valueAsNumber={::name}`: the number or range input shows [value], each input writes its number back, `NaN` when the field is empty. */
fun ElementScope.bindNumber(value: () -> Double, change: (Double) -> Unit) {
	val control = element.unsafeCast<FormControl>()
	/** Like [bindValue], what the user typed in a server rendered input is kept. */
	if (!(this as DomElementScope).created && control.value != control.defaultValue) change(control.valueAsNumber)
	/** A write with the same number would move the caret: `1.` reads as 1, and must stay `1.`. */
	Effect {
		val current = value()
		val shown = control.valueAsNumber
		if (shown != current && !(shown.isNaN() && current.isNaN())) control.valueAsNumber = current
	}
	on("input") { change(control.valueAsNumber) }
}

/**
 * `value={::name}` on a `<select>`: the picked option is the one whose value is [value], each pick writes its value back. The options are built after the
 * select, so the first write waits for them. A list of options that changes later keeps the pick of the browser until the state changes.
 */
fun ElementScope.bindSelect(value: () -> String, change: (String) -> Unit) {
	val control = element.unsafeCast<SelectControl>()
	if (!(this as DomElementScope).created && pickedOne(control.options)) change(control.value)
	Effect(deferred = true) {
		val current = value()
		if (control.value != current) control.value = current
	}
	on("change") { change(control.value) }
}

/** `value={::names}` on a `<select multiple>`: the options whose value is in [values] are picked, each pick writes the values of the picked options back. */
fun ElementScope.bindSelectMany(values: () -> List<String>, change: (List<String>) -> Unit) {
	val control = element.unsafeCast<SelectControl>()
	fun read(): List<String> {
		val options = control.options
		return (0 until options.length.unsafeCast<Int>()).filter { options[it].selected == true }.map { options[it].value.unsafeCast<String>() }
	}
	if (!(this as DomElementScope).created && picked(control.options)) change(read())
	Effect(deferred = true) {
		val current = values()
		val options = control.options
		for (index in 0 until options.length.unsafeCast<Int>()) options[index].selected = options[index].value.unsafeCast<String>() in current
	}
	on("change") { change(read()) }
}

/** Whether the user picked an option of a server rendered select: the picked ones aren't the ones the HTML marked. */
private fun picked(options: dynamic): Boolean = (0 until options.length.unsafeCast<Int>()).any { options[it].selected != options[it].defaultSelected }

/**
 * Like [picked] for a select of one option, which shows its first option when the HTML marks none, so that one isn't a pick. The ones the HTML marked
 * are the defaults, and the first of them is the shown one.
 */
private fun pickedOne(options: dynamic): Boolean {
	val count = options.length.unsafeCast<Int>()
	val shown = (0 until count).firstOrNull { options[it].defaultSelected == true } ?: 0
	return (0 until count).any { (options[it].selected == true) != (it == shown) }
}

/** `group={::name}` on a radio: it is checked when [group] is its value, and writes its value there when it gets checked. */
fun ElementScope.bindRadio(group: () -> String, change: (String) -> Unit) {
	val control = element.unsafeCast<FormControl>()
	if (!(this as DomElementScope).created && control.checked != control.defaultChecked) change(control.value)
	Effect { control.checked = group() == control.value }
	/** A radio only hears `change` when it gets checked, the others of its group follow the state. */
	on("change") { if (control.checked) change(control.value) }
}

/** `group={::names}` on a checkbox: it is checked when its value is in [group], and adds or removes it when it changes. */
fun ElementScope.bindCheckboxes(group: () -> List<String>, change: (List<String>) -> Unit) {
	val control = element.unsafeCast<FormControl>()
	fun update(checked: Boolean): List<String> = group().let { if (checked) it + control.value else it - control.value }
	if (!(this as DomElementScope).created && control.checked != control.defaultChecked) change(update(control.checked))
	Effect { control.checked = control.value in group() }
	on("change") { change(update(control.checked)) }
}

/** `open={::name}` on a `<details>`: it is open when [open] holds, and each toggle writes its state back. */
fun ElementScope.bindOpen(open: () -> Boolean, change: (Boolean) -> Unit) {
	val details = element.unsafeCast<Details>()
	Effect { details.open = open() }
	on("toggle") { change(details.open) }
}

/** `checked={::name}`: the checkbox shows [checked], each change writes its state back through [change]. */
fun ElementScope.bindChecked(checked: () -> Boolean, change: (Boolean) -> Unit) {
	val control = element.unsafeCast<FormControl>()
	/** Like [bindValue], a box the user clicked before the page hydrated keeps its state. */
	if (control.checked != control.defaultChecked) change(control.checked)
	Effect { control.checked = checked() }
	on("change") { change(control.checked) }
}
