package io.github.ayfri.lithe

import androidx.compose.runtime.Updater
import web.dom.Element

/** `@@value`: the input or textarea shows [value], each input writes its text back through [change]. */
fun ElementScope.bindValue(value: String, change: (String) -> Unit) {
	/** A write with the same text would move the caret to the end. */
	Updater<Element>(composer).set(value) { if (asDynamic().value != it) asDynamic().value = it }
	Updater<Element>(composer).set(change) {
		val element = asDynamic()
		element.oninput = { _: Any? -> it(element.value.unsafeCast<String>()) }
	}
}

/** `@@checked`: the checkbox shows [checked], each change writes its state back through [change]. */
fun ElementScope.bindChecked(checked: Boolean, change: (Boolean) -> Unit) {
	Updater<Element>(composer).set(checked) { asDynamic().checked = it }
	Updater<Element>(composer).set(change) {
		val element = asDynamic()
		element.onchange = { _: Any? -> it(element.checked.unsafeCast<Boolean>()) }
	}
}
