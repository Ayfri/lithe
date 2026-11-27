package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class StaticTest : ExampleTest("examples/features/static", styled = true, inert = true) {
	@Test
	fun aPageNothingCanChangeShipsNoClient() = page {
		assertEquals("Static page", string("document.title"))
		assertEquals("No JavaScript, 2026", text("h2"))
		assertEquals("Written in 2026", text("#recent"))
		assertEquals("0", string("String(document.scripts.length)"))
		/** The scoped style applies to the server markup. */
		assertEquals("1px", string("getComputedStyle(document.querySelector('section')).borderTopWidth"))
	}
}
