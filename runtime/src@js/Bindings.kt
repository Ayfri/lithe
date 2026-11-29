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

/** `checked={::name}`: the checkbox shows [checked], each change writes its state back through [change]. */
fun ElementScope.bindChecked(checked: () -> Boolean, change: (Boolean) -> Unit) {
	val control = element.unsafeCast<FormControl>()
	/** Like [bindValue], a box the user clicked before the page hydrated keeps its state. */
	if (control.checked != control.defaultChecked) change(control.checked)
	Effect { control.checked = checked() }
	on("change") { change(control.checked) }
}
