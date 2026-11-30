package website.pages

import website.demos.demoSources

/** A file the playground starts from. */
class Preset(val name: String, val source: String)

/**
 * The demos of the site that build alone, and a file with mistakes that shows the diagnostics. `Tips` calls an API route of the site and `Boundary`
 * renders `Gauge`, another file, which the build of the playground doesn't have.
 */
val PRESETS = listOf("Counter", "Temperature", "Todos", "Swatch").map { Preset(it, demoSources.getValue(it)) } + Preset(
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

/** The views of the output pane, by the key of their tab: what the build runs and renders, then what the Lithe compiler writes. */
val TABS = listOf(
	"preview" to "Preview",
	"html" to "HTML",
	"script" to "JavaScript",
	"js" to "Kotlin, browser",
	"jvm" to "Kotlin, static",
	"css" to "CSS",
)
