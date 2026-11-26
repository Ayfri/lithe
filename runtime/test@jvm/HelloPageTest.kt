package io.github.ayfri.lithe

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlin.io.path.Path
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

/** Checks that `examples/hello/resources/index.html` embeds the render of a mirror of hello's `Counter`, since hello only builds for JS. */
class HelloPageTest {
	@Test
	fun rendersTheHtmlOfTheHelloPage() {
		val html = renderToString {
			var count by remember { mutableIntStateOf(0) }
			StaticHtml("<h1>Hello from Lithe</h1>")
			Element("button", { attr("type", "button"); on("click") { count++ } }) {
				Text("Count: ")
				Text(count.toString())
			}
			if (count > 0) Element("p", { attr("class", if (count % 2 == 0) "even" else "odd") }) { Text("Clicked") }
		}
		assertEquals("""<h1>Hello from Lithe</h1><button type="button">Count: 0</button>""", html)
		assertContains(Path("../examples/hello/resources/index.html").readText(), """<main id="app">$html</main>""")
	}
}
