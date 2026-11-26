import io.github.ayfri.lithe.derived
import io.github.ayfri.lithe.state

var note by state("hello")

object Settings {
	var volume by state("30")
	val muted by derived { volume == "0" }
}

class Form {
	var name by state("Ada")
	var accepted by state(false)
}
