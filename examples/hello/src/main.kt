import io.github.ayfri.lithe.escapeHtml
import kotlinx.browser.document

fun main() {
	document.getElementById("app")?.innerHTML = "<h1>${escapeHtml("Hello from Lithe")}</h1>"
}
