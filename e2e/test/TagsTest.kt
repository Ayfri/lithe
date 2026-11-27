package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class TagsTest : ExampleTest("examples/features/tags", styled = true) {
	private fun Page.tags() = string("[...document.querySelectorAll('#title, .shape')].map(element => element.localName).join()")

	@Test
	fun aNewNameBuildsTheElementAgain() = page {
		assertEquals("h2,circle", tags())
		click("#title")
		assertEquals("Level 2, 1 clicks", text("#title"))

		click("#deeper")
		assertEquals("h3,rect", tags())
		assertEquals("Level 3, 1 clicks", text("#title"))
		assertEquals("rgb(70, 130, 180)", string("getComputedStyle(document.querySelector('#title')).color"))
		click("#title")
		assertEquals("Level 3, 2 clicks", text("#title"))
		assertEquals("http://www.w3.org/2000/svg", string("document.querySelector('.shape').namespaceURI"))
	}
}
