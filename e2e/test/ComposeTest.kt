package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ComposeTest : ExampleTest("examples/features/compose") {
	/** What the browser adds to the empty island: two Compose buttons, the `Div` of the nested component and its button. */
	private val island = listOf("added <button>", "added <button>", "added <div>", "added <button>")

	@Test
	fun litheAndComposeMountEachOtherAndKeepTheirState() = page(hydrationChanges = island, hydratedText = "Lithe 0Compose 0ToggleNested Lithe 0") {
		click("#lithe")
		click("#compose")
		click(".badge")
		assertEquals("Lithe 1", text("#lithe"))
		assertEquals("Compose 1", text("#compose"))
		assertEquals("Nested Lithe 1", text("#nested .badge"))

		click("#toggle")
		assertNull(text("#nested"))
		assertEquals("disposed", string("document.body.dataset.badge"), "the nested component is disposed with its element")
		click("#toggle")
		assertEquals("Nested Lithe 0", text("#nested .badge"))
		click("#compose")
		assertEquals("Compose 2", text("#compose"))
	}
}
