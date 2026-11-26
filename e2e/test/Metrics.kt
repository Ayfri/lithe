package io.github.ayfri.lithe.e2e

import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/** The cost of each example, written to `build/lithe/e2e-metrics.md`. */
object Metrics {
	private const val LOADS = 10
	private val rows = sortedMapOf<String, String>()

	/**
	 * Reloads the page [LOADS] times from the warm cache and measures from the end of parsing to `DOMContentLoaded`, which covers fetching, running and
	 * hydrating the module.
	 */
	fun record(name: String, site: Site, page: Page, url: String) {
		val times = List(LOADS) {
			page.navigate(url)
			page.eval("(() => { const [n] = performance.getEntriesByType('navigation'); return n.domContentLoadedEventStart - n.domInteractive })()")
				.jsonPrimitive.double
		}.sorted()
		val (js, jsGzip) = site.sizes("app.mjs")
		val (css, _) = site.sizes("app.css")
		val html = site.sizes("index.html").first
		val median = (times[LOADS / 2 - 1] + times[LOADS / 2]) / 2
		val (typical, fastest, slowest) = listOf(median, times.first(), times.last()).map { "%.1f".format(Locale.ROOT, it) }
		rows[name] = "| $name | ${site.buildMillis} | $html | $css | $js | $jsGzip | $typical | $fastest - $slowest |"
		val report = project.resolve("build/lithe/e2e-metrics.md")
		report.parent.createDirectories()
		report.writeText(
			"| Example | Build ms | HTML bytes | CSS bytes | JS bytes | JS gzip | Load to hydrated ms (median of $LOADS) | min - max |\n" +
				"|---|---:|---:|---:|---:|---:|---:|---:|\n" + rows.values.joinToString("\n", postfix = "\n"),
		)
		println(rows.getValue(name))
	}
}
