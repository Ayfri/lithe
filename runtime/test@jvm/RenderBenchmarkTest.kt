package io.github.ayfri.lithe

import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.time.measureTime

/** Times static rendering of a page of 1,000 rows, with `LITHE_BENCH` set. */
class RenderBenchmarkTest {
	private class Row(val id: Int, val label: String)

	private val rows = List(1_000) { Row(it, "row <$it> & \"friends\" of a long enough label to escape") }

	context(_: Ui)
	private fun page() {
		var selected by state(3)
		val visible by derived { rows }
		Element("table", { attr("class", "table") }) {
			Element("tbody") {
				Each({ loopItems(visible) }, { it.id }) { row ->
					Element("tr", { attr("class") { spaced("row", "danger" on (selected == row().id)) } }) {
						Element("td", { attrValue("data-id") { row().id } }) { Text { textOf(row().id) } }
						Element("td", { attr("style") { joinStyles(styleEntry("width", row().id * 1.5), styleEntry("color", "red")) } }) { Text { row().label } }
						StaticHtml("<td><button type=\"button\">x</button></td>")
					}
				}
			}
		}
	}

	@Test
	fun render() {
		assumeTrue(System.getenv("LITHE_BENCH") != null, "Set LITHE_BENCH to run the benchmarks")
		var length = 0
		val times = List(600) { measureTime { length = renderToString { page() }.length }.inWholeMicroseconds / 1000.0 }.drop(300).sorted()
		println("Render 1k rows, $length chars: median ${times[times.size / 2]} ms, p10 ${times[times.size / 10]} ms, p90 ${times[times.size * 9 / 10]} ms")
	}
}
