package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class MarkupTest : ExampleTest("examples/features/markup") {
	@Test
	fun rendersTextWhitespaceAndRawContent() = page {
		assertEquals("Hello Lithe, you pay 30 < 40 & more.", text("#greeting"))
		assertEquals("One two three four", text("#inline"))
		assertEquals("  two spaces\n    four spaces\n", text("#pre"))
		assertEquals("val map = mapOf(\"a\" to 1).filter { it.value > 0 } // @literal", text("#raw"))
		assertEquals("fun greet() { println(\"{hi}\") }", text("#block"))
		assertEquals("line one\nline Lithe", string("document.querySelector('#area').value"))
		assertEquals("TBODY", string("document.querySelector('td').closest('table > *').tagName"))
		assertEquals("trusted & raw", text("#html"))
		assertEquals(
			"/users/Lithe|Profile of \"Lithe\"|30|false|false",
			string("(a => [a.getAttribute('href'), a.title, a.dataset.price, a.getAttribute('aria-hidden'), a.hasAttribute('data-missing')].join('|'))(document.querySelector('a'))"),
		)
		assertEquals("http://www.w3.org/2000/svg", string("document.querySelector('circle').namespaceURI"))
		assertEquals("<Lithe>", string("JSON.parse(document.querySelector('script[type=\"application/ld+json\"]').textContent).name"))
		assertEquals(" A comment kept in the page ", string("document.querySelector('#app').firstChild.data"))
		click("#count")
		assertEquals("1", text("#count"))
	}
}
