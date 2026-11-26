package io.github.ayfri.lithe

import kotlin.test.Test
import kotlin.test.assertEquals

class HtmlTest {
	@Test
	fun escapesMarkupCharacters() {
		assertEquals("&lt;a href=&quot;x&quot;&gt;Tom &amp; Jerry&lt;/a&gt;", escapeHtml("<a href=\"x\">Tom & Jerry</a>"))
	}

	@Test
	fun keepsPlainTextUntouched() {
		assertEquals("Hello, l'ami", escapeHtml("Hello, l'ami"))
	}
}
