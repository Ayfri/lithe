import io.github.ayfri.lithe.hydrate
import kotlinx.browser.document

fun main() {
	hydrate(document.getElementById("app")!!) { Counter() }
}
