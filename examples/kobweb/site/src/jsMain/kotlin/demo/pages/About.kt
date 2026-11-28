package demo.pages

import androidx.compose.runtime.Composable
import com.varabyte.kobweb.core.Page
import com.varabyte.kobweb.navigation.Anchor
import org.jetbrains.compose.web.dom.H1
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Text

@Page
@Composable
fun AboutPage() {
	H1 { Text("About") }
	P { Text("Leaving the home page disposes its Lithe component, coming back mounts a new one.") }
	Anchor("/") { Text("Home") }
}
