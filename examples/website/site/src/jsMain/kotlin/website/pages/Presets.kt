package website.pages

import website.demos.demoSources

/** A file the playground starts from. */
class Preset(val name: String, val source: String)

/** The demos of the site, and a file with mistakes that shows the diagnostics. */
val PRESETS = listOf("Counter", "Temperature", "Todos", "Tips", "Boundary", "Swatch").map { Preset(it, demoSources.getValue(it)) } + Preset(
	"Mistakes",
	"""
		<script kotlin>
			var total by state(0)
			var unused by state(1)
		</script>

		<p>
			<div>A block element inside a paragraph</div>
		</p>
		<img src="/favicon.svg">
		<button @onclick={total++}>{total}</button>

		<style>
			.missing { color: red; }
		</style>
	""".trimIndent() + "\n",
)

/** The outputs of the compiler, by the key of their tab. */
val TABS = listOf("js" to "Browser", "jvm" to "Static rendering", "css" to "CSS")
