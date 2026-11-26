import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.ayfri.lithe.Element
import io.github.ayfri.lithe.StaticHtml
import io.github.ayfri.lithe.Text
import io.github.ayfri.lithe.attr
import io.github.ayfri.lithe.on

@Composable
fun Counter() {
	var count by remember { mutableIntStateOf(0) }
	StaticHtml("<h1>Hello from Lithe</h1>")
	Element("button", { attr("type", "button"); on("click") { count++ } }) {
		Text("Count: ")
		Text(count.toString())
	}
	if (count > 0) Element("p", { attr("class", if (count % 2 == 0) "even" else "odd") }) { Text("Clicked") }
}
