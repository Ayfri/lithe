package io.github.ayfri.lithe

/** The members of `<input>` and `<textarea>` that hold what the user typed or checked. */
internal external interface FormControl {
	var value: String
	var checked: Boolean
	val type: String

	/** What the HTML gives the control, which stays when the user changes it. */
	val defaultValue: String
	val defaultChecked: Boolean
}
