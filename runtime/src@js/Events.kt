package io.github.ayfri.lithe

import androidx.compose.runtime.Updater
import web.dom.Element
import web.events.Event

/** Like [on], the listener receives the event: `onEvent<MouseEvent>("click") { event -> }`. */
fun <E : Event> ElementScope.onEvent(type: String, listener: (E) -> Unit) = Updater<Element>(composer).set(listener) {
	asDynamic()["on$type"] = it
}
