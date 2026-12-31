package io.github.ayfri.lithe.e2e

import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.concurrent.write
import kotlin.test.Test
import kotlin.test.assertEquals

class BoundariesTest : ExampleTest("examples/features/boundaries") {
	private fun Page.present(selector: String) = string("String(document.querySelector(${quote(selector)}) !== null)")

	private fun Page.texts(selector: String) = string("[...document.querySelectorAll('$selector')].map(node => node.textContent).join('|')")

	/** A content that throws while the page hydrates loses the server's nodes, and its fallback is built anew. */
	private fun boundaries(test: Page.() -> Unit) = page(hydrationChanges = null, hydratedText = null, replacedNodes = REPLACED, test = test)

	@Test
	fun aBoundaryShowsItsFallbackWhenTheContentThrowsAndTriesAgain() = boundaries {
		assertEquals("ok", text("#risky"))
		click("#break")
		/** An effect of the content threw while the page updated: the fallback takes its place, and nothing around it moves. */
		assertEquals("Failed: boom", text("#error"))
		assertEquals("false", present("#risky"))
		assertEquals("after", text("#after"))
		/** Trying again while it is still broken throws while the content builds, which the boundary takes as well. */
		click("#retry")
		assertEquals("Failed: boom", text("#error"))
		assertEquals("Retry 1", text("#retry"))
		click("#fix")
		click("#retry")
		assertEquals("ok", text("#risky"))
		assertEquals("false", present("#error"))
		/** A `retry` called late leaves the content and its state alone. */
		click("#clicks")
		click("#later")
		assertEquals("Clicks 1", text("#clicks"))
	}

	@Test
	fun aBoundaryTakesWhatThrowsWhileThePageIsRenderedAtBuildTime() = boundaries {
		/** The content adopted a paragraph of the fallback before it threw, and what follows the boundary stays. */
		assertEquals("Caught: always", text("#static"))
		assertEquals("after", text("#after"))
		assertEquals("false", present("#never"))
		/** The title the content set before it failed went with it, on the server and in the browser. */
		assertEquals("Lithe - Error boundaries", string("document.title"))
		/** A fallback built anew still takes over its head elements, whether the content failed as it built or through one of its effects. */
		assertEquals("2 2",string("window.__caught + ' ' + [...document.head.querySelectorAll('script')].filter(it => it.text.includes('__caught')).length"))
	}

	@Test
	fun aContentThatThrowsInTheBrowserOnlyTakesNothingOfWhatFollows() = boundaries {
		assertEquals("Outer|Inner caught|between", texts("#nested p"))
		assertEquals("Outer caught|next", texts("#outer p"))
		assertEquals("a|Rendered|no b|c|Rendered", texts("#rows p"))
		click("#reverse")
		assertEquals("c|Rendered|no b|a|Rendered", texts("#rows p"))
	}

	@Test
	fun anHtmlIsOnlyWrittenWhenItChanges() = boundaries {
		eval("document.querySelector('#html b').marked = true")
		click("#like")
		assertEquals("true", string("String(document.querySelector('#html b').marked)"))
		click("#like")
		assertEquals("popular", text("#html b"))
	}

	@Test
	fun anHtmlWhoseFirstValueFailsInTheBrowserShowsTheNextOne() {
		assumeTrue(Chrome.executable != null, "No Chrome found, set CHROME to its path")
		val site = Site.of("examples/features/boundaries")
		quiet.write {
			Chrome.shared.page().use { page ->
				page.beforeEveryLoad("")
				site.serve({ it.replaceFirst("<html", "<html data-fail") }) { url ->
					page.navigate(url)
					assertEquals("server", page.text("#late"))
					page.click("#ready")
					assertEquals("ready", page.text("#late"))
				}
			}
		}
	}

	private companion object {
		/**
		 * What the contents that throw hold between their marks: `#static`, the one that leaves no node, the inner one of `#nested`, `#outer` and the second
		 * row.
		 */
		val REPLACED = List(12) { "#comment" } + List(7) { "<p>" } + List(8) { "#text" }
	}
}
