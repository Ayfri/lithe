package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class SharedTest : ExampleTest("examples/features/shared") {
	private fun Page.value(selector: String) = string("document.querySelector('$selector').value")

	@Test
	fun stateOfKotlinFilesObjectsAndClassesBindsAndIsShared() = page {
		assertEquals("hello | 30 | false", text("#summary"))
		type("#note", "bye")
		type("#volume", "0")
		assertEquals("bye | 0 | true", text("#summary"))
		assertEquals("0", value("#bound"))
		type("#bound", "7")
		assertEquals("7", value("#volume"))
		assertEquals("bye | 7 | false", text("#summary"))

		type("#editor", "Grace")
		assertEquals("Grace", value("#name"))
		click("#accepted")
		assertEquals("Grace true", text("#form"))
	}
}
