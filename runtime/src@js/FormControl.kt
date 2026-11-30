package io.github.ayfri.lithe

/** The members of `<input>`, `<textarea>`, `<select>` and `<option>` that hold what the user typed, checked or picked. */
internal external interface FormControl {
	var value: String
	var valueAsNumber: Double
	var checked: Boolean
	var selected: Boolean
	val type: String

	/** What the HTML gives the control, which stays when the user changes it. */
	val defaultValue: String
	val defaultChecked: Boolean
}

/** The members of `<select>` that hold its options. */
internal external interface SelectControl : FormControl {
	val options: dynamic
}

/** The members of `<details>`. */
internal external interface Details {
	var open: Boolean
}
