package io.github.ayfri.lithe

/** The members of `<input>`, `<textarea>` and `<option>` that hold what the user typed, checked or picked. */
internal external interface FormControl {
	var value: String
	var checked: Boolean
	var selected: Boolean
	val type: String

	/** What the HTML gives the control, which stays when the user changes it. */
	val defaultValue: String
	val defaultChecked: Boolean
}
