import io.github.ayfri.lithe.Choose
import io.github.ayfri.lithe.Element
import io.github.ayfri.lithe.StaticHtml
import io.github.ayfri.lithe.Text
import io.github.ayfri.lithe.Ui
import io.github.ayfri.lithe.state

/** The runtime used by hand: this is what the compiler writes for a component. */
context(_: Ui)
fun Counter() {
	var count by state(0)
	StaticHtml("<h1>Hello from Lithe</h1>")
	Element("button", { attr("type", "button"); on("click") { count++ } }) {
		Text("Count: ")
		Text { count.toString() }
	}
	Choose({ if (count > 0) 0 else -1 }) {
		Element("p", { attr("class") { if (count % 2 == 0) "even" else "odd" } }) { Text("Clicked") }
	}
}
