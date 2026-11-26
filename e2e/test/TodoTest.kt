package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

/** The example that combines every feature in one app. */
class TodoTest : ExampleTest("examples/todo", styled = true) {
	private fun Page.items() = string("[...document.querySelectorAll('#todos li span')].map(item => item.textContent).join('|')")

	@Test
	fun addsTogglesFiltersAndRemovesTasks() = page(hydrationChanges = listOf("<div> data-ready=div")) {
		/** `mount` ran after hydration with the ref already set. */
		assertEquals("input", string("document.documentElement.dataset.mounted"))
		assertEquals("2 todos", string("document.title"))
		type("#draft", "Ship it")
		assertEquals("false", string("String(document.querySelector('#add').disabled)"))
		click("#add")
		assertEquals("Write the compiler|Test it end to end|Ship it", items())
		assertEquals("", string("document.querySelector('#draft').value"))
		assertEquals("3 todos", string("document.title"))
		assertEquals("2", string("document.documentElement.dataset.previousCount"))

		click("#todos li:nth-child(3) input")
		assertEquals("1", text("#open"))
		click("#show-done")
		assertEquals("Test it end to end", items())
		assertEquals("Only one task shown.", text("#summary"))
		click("#show-done")

		click("#todos li:nth-child(1) button")
		assertEquals("Test it end to end|Ship it", items())
		assertEquals("50% done", text("#percent"))
	}
}
