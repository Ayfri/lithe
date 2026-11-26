package io.github.ayfri.lithe.devserver

import kotlin.test.Test
import kotlin.test.assertEquals

class ContentTypeTest {
	@Test
	fun scriptsAreJavaScriptWhateverTheCase() {
		assertEquals("text/javascript; charset=utf-8", contentType("APP.JS"))
		assertEquals("text/javascript; charset=utf-8", contentType("APP.MJS"))
	}

	@Test
	fun sourceMapsAreJsonWithoutCharset() {
		assertEquals("application/json", contentType("x.js.map"))
	}

	@Test
	fun htmExtensionIsHtmlSoItGetsTheClient() {
		assertEquals("text/html; charset=utf-8", contentType("page.htm"))
	}

	@Test
	fun unknownExtensionsAreBinary() {
		assertEquals("application/octet-stream", contentType("data.bin"))
		assertEquals("application/octet-stream", contentType("README"))
	}
}
