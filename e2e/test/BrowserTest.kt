package io.github.ayfri.lithe.e2e

import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.concurrent.write
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals

/** What only a browser can show of the runtime, on the page of `e2e/browser`, which no size is measured on. */
class BrowserTest {
	/** Hydration must agree with the server HTML, and both platforms write their own string functions. */
	@Test
	fun theServerAndTheBrowserReadStringsTheSame() {
		val site = Site.of("e2e/browser")
		assumeTrue(Chrome.executable != null, "No Chrome found, set CHROME to its path")
		quiet.write {
			site.serve { url ->
				Chrome.shared.page().use { page ->
					/** Also enables the `Page` events, which `navigate` waits for. */
					page.beforeEveryLoad("")
					page.navigate(url)
					page.frame()
					val html = quote(site.dist.resolve("index.html").readText())
					val server = page.string("new DOMParser().parseFromString($html, 'text/html').querySelector('#server').textContent")
					assertEquals(server!!.lines(), page.string("document.querySelector('#browser').textContent")!!.lines())
				}
			}
		}
	}
}
