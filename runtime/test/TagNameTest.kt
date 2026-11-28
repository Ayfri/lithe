package io.github.ayfri.lithe

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TagNameTest {
	@Test
	fun onlyANameThatCantStartMoreMarkupNamesAnElement() {
		for (name in listOf("h1", "my-card", "linearGradient")) assertEquals(name, tagName(name))
		val readAsText = listOf("script", "style", "sTyle", "textarea", "title", "xmp", "iframe", "noembed", "noframes", "noscript", "noScript", "plaintext")
		for (name in listOf("", "1h", "H1", "div onclick=x", "a>", "img/") + readAsText) {
			assertFailsWith<IllegalArgumentException>(name) { tagName(name) }
		}
	}
}
