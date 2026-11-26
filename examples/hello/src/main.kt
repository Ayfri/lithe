import io.github.ayfri.lithe.hydrate
import web.dom.ElementId
import web.dom.document

fun main() {
	hydrate(document.getElementById(ElementId("app"))!!) { Counter() }
}
