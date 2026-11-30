package demo.pages

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.varabyte.kobweb.core.Page
import com.varabyte.kobweb.navigation.Anchor
import demo.components.Counter
import io.github.ayfri.lithe.compose.Lithe
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.H1
import org.jetbrains.compose.web.dom.Text

@Page
@Composable
fun HomePage() {
	H1 { Text("Lithe in a Kobweb page") }
	/** The component gets a composable back, which follows the Lithe state `count` and keeps its own Compose state. */
	Lithe({ id("counter") }) {
		Counter(start = { 3 }, badge = { { count -> Badge(count) } })
	}
	Anchor("/about") { Text("About") }
	Anchor("/docs") { Text("Docs, a page written in Lithe") }
}

@Composable
private fun Badge(count: Int) {
	var clicks by remember { mutableStateOf(0) }
	Button({ id("badge"); onClick { clicks++ } }) { Text("Compose reads $count, clicked $clicks times") }
}
