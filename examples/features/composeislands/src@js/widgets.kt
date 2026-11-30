package widgets

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.jetbrains.compose.web.attributes.ButtonType
import org.jetbrains.compose.web.attributes.type
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/** A Compose button that counts its own clicks. */
@Composable
fun Clicks() {
	var clicks by remember { mutableStateOf(0) }
	Button({ id("compose"); type(ButtonType.Button); onClick { clicks++ } }) { Text("Compose $clicks") }
}

/** Shows the value the Lithe state gives it, which recomposes when it changes. */
@Composable
fun Shown(value: Int) {
	Span({ id("shown") }) { Text("Compose reads $value") }
}
