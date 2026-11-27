package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ComposeTest : ExampleTest("examples/features/compose") {
	/**
	 * What the browser adds to the empty hosts: the two Compose buttons of the island with the `Div` of its nested component and its button, then the
	 * button and the span of the two composable tags.
	 */
	private val composed = listOf("added <button>", "added <button>", "added <div>", "added <button>", "added <button>", "added <span>")

	private val text = "Lithe 0Compose 0ToggleNested Lithe 0Total 0, 0 clicks even"

	@Test
	fun composableTagsRecomposeInPlace() = page(hydrationChanges = composed, hydratedText = text) {
		click("#total")
		assertEquals("Total 0, 1 clicks", text("#total"))
		click("#lithe")
		frame()
		assertEquals("Total 1, 1 clicks", text("#total"), "a new argument recomposes and keeps what the composable remembers")
		assertEquals("odd", text("#parity"), "a tag follows the composable its name holds")
		click("#lithe")
		frame()
		assertEquals("even", text("#parity"))
		assertEquals("1", string("String(document.querySelectorAll('#parity').length)"))
	}

	@Test
	fun litheAndComposeMountEachOtherAndKeepTheirState() = page(hydrationChanges = composed, hydratedText = text) {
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
