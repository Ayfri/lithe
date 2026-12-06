package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class BoundariesTest : ExampleTest("examples/features/boundaries") {
	private fun Page.present(selector: String) = string("String(document.querySelector(${quote(selector)}) !== null)")

	@Test
	fun aBoundaryShowsItsFallbackWhenTheContentThrowsAndTriesAgain() = page {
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
	}

	@Test
	fun aBoundaryTakesWhatThrowsWhileThePageIsRenderedAtBuildTime() = page {
		/** The server wrote the fallback and the browser built it again, so the page is as it was. */
		assertEquals("Caught: always", text("#static"))
		assertEquals("false", present("#never"))
		/** The title the content set before it failed went with it, on the server and in the browser. */
		assertEquals("Lithe - Error boundaries", string("document.title"))
	}
}
