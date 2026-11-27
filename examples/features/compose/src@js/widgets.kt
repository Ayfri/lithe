package widgets

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.ayfri.lithe.Ui
import io.github.ayfri.lithe.compose.Lithe
import org.jetbrains.compose.web.attributes.ButtonType
import org.jetbrains.compose.web.attributes.type
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/** Shows [value] next to how many times it was clicked, which `remember` keeps while the arguments change. */
@Composable
fun Total(value: Int, label: String) {
	var clicks by remember { mutableStateOf(0) }
	Button({ id("total"); type(ButtonType.Button); onClick { clicks++ } }) { Text("$label $value, $clicks clicks") }
}

@Composable
fun Parity(parity: String) {
	Span({ id("parity") }) { Text(parity) }
}

/** A Compose HTML counter next to the Lithe component [nested], which the second button takes out of the composition and puts back. */
@Composable
fun Counter(nested: context(Ui) () -> Unit) {
	var count by remember { mutableStateOf(0) }
	var shown by remember { mutableStateOf(true) }
	Button({ id("compose"); type(ButtonType.Button); onClick { count++ } }) { Text("Compose $count") }
	Button({ id("toggle"); type(ButtonType.Button); onClick { shown = !shown } }) { Text("Toggle") }
	if (shown) Lithe({ id("nested") }, nested)
}
