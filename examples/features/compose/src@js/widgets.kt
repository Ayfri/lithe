package widgets

import androidx.compose.runtime.Composition
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.jetbrains.compose.web.attributes.ButtonType
import org.jetbrains.compose.web.attributes.type
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Text
import org.jetbrains.compose.web.renderComposable

/**
 * A Compose HTML counter composed into [element], with a `Div` it owns where [mountLithe] puts a Lithe component. [mountLithe] returns the disposal of
 * what it mounted, which runs when the `Div` leaves the composition.
 */
fun composeCounter(element: web.dom.Element, mountLithe: (web.dom.Element) -> () -> Unit): Composition =
	renderComposable(element.unsafeCast<org.w3c.dom.Element>()) {
		var count by remember { mutableStateOf(0) }
		var shown by remember { mutableStateOf(true) }
		Button({ id("compose"); type(ButtonType.Button); onClick { count++ } }) { Text("Compose $count") }
		Button({ id("toggle"); type(ButtonType.Button); onClick { shown = !shown } }) { Text("Toggle") }
		if (shown) Div({
			id("nested")
			ref { host ->
				val dispose = mountLithe(host.unsafeCast<web.dom.Element>())
				onDispose { dispose() }
			}
		})
	}
