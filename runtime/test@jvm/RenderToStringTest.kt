package io.github.ayfri.lithe

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RenderToStringTest {
	@Test
	fun keepsAttributeOrderAndRendersNullAndEmptyValues() {
		val html = renderToString {
			Element("button", { attr("type", "button"); attr("title", null); attr("disabled", "") })
		}
		assertEquals("""<button type="button" disabled></button>""", html)
	}

	@Test
	fun escapesTextAndAttributesDifferently() {
		val html = renderToString {
			Element("p", { attr("title") { "x\"<&" } }) { Text("a < b & \"c\" > d") }
		}
		assertEquals("""<p title="x&quot;<&amp;">a &lt; b &amp; "c" > d</p>""", html)
	}

	@Test
	fun writesVoidElementsWithoutClosingTag() {
		val html = renderToString {
			Element("br")
			Element("img", { attr("src", "a"); attr("alt", "") })
		}
		assertEquals("""<br><img src="a" alt>""", html)
	}

	@Test
	fun omitsListeners() {
		val html = renderToString { Element("button", { on("click") { error("never called") } }) { Text("x") } }
		assertEquals("<button>x</button>", html)
	}

	@Test
	fun concatenatesNestedElementsWithoutWhitespace() {
		val html = renderToString {
			Element("ul") {
				Element("li") { Text("a") }
				Element("li") { Element("b") { Text { "b" } } }
			}
		}
		assertEquals("<ul><li>a</li><li><b>b</b></li></ul>", html)
	}

	@Test
	fun mergesAdjacentTextsAndSkipsEmptyOnes() {
		val html = renderToString {
			Element("p") {
				Text("a")
				Text("")
				Text { "b" }
			}
		}
		assertEquals("<p>ab</p>", html)
	}

	@Test
	fun writesStaticHtmlVerbatim() {
		val html = renderToString {
			Text("a")
			StaticHtml("<b>x&amp;</b>")
			Text("c")
		}
		assertEquals("a<b>x&amp;</b>c", html)
	}

	@Test
	fun doesNotEscapeScriptAndStyleText() {
		val html = renderToString {
			Element("script") { Text("if (a < b && c) {}") }
			Element("style") { Text("a > b { }") }
		}
		assertEquals("<script>if (a < b && c) {}</script><style>a > b { }</style>", html)
	}

	@Test
	fun refusesRawTextContainingItsOwnEndTag() {
		assertFailsWith<IllegalArgumentException> { renderToString { Element("style") { Text("a{}</STYLE><script>x</script>") } } }
		assertFailsWith<IllegalArgumentException> { renderToString { Element("script") { Text("</script") } } }
		assertFailsWith<IllegalArgumentException> { renderToString { RawElement("script") { "</script>" } } }
	}

	@Test
	fun writesSpreadAttributesAndLeavesNullOnesOut() {
		val html = renderToString {
			Element("a", { attributes { mapOf("href" to "/?a=1&b=\"2\"", "hidden" to "", "title" to null, "data-x:y.z" to "<") } })
		}
		assertEquals("""<a href="/?a=1&amp;b=&quot;2&quot;" hidden data-x:y.z="<"></a>""", html)
	}

	/** A spread map can hold names that come from data, which must not turn into more markup. */
	@Test
	fun refusesAttributeNamesThatWouldWriteMoreMarkup() {
		for (name in listOf("", "x onload=alert(1)", "x><script>", "a=b", "a/b", "a\"b", "a'b", "a<b", "a\tb", "a\u0000b")) {
			assertFailsWith<IllegalArgumentException>(name) { renderToString { Element("p", { attributes { mapOf(name to "v") } }) } }
		}
	}

	@Test
	fun escapesCarriageReturnsInTextAndAttributes() {
		val html = renderToString { Element("p", { attr("title", "a\r\nb") }) { Text("c\r\nd") } }
		assertEquals("<p title=\"a&#13;\nb\">c&#13;\nd</p>", html)
	}

	@Test
	fun doublesTheNewlineTheParserDropsAfterPreAndTextarea() {
		val html = renderToString {
			Element("pre") { Text("\nx") }
			Element("textarea") { Text("y") }
			Element("pre") { Element("b") { Text("\nz") } }
		}
		assertEquals("<pre>\n\nx</pre><textarea>y</textarea><pre><b>\nz</b></pre>", html)
	}

	@Test
	fun rendersCurrentStateDerivedValuesAndControlFlow() {
		val html = renderToString {
			var count by state(1)
			val doubled by derived { count * 2 }
			val items by derived { listOf("a", "b") }
			Element("p") { Text { "$doubled" } }
			count += 1
			Element("ul") { Each({ items }) { item -> Element("li") { Text { "${item()}$doubled" } } } }
			Choose({ if (count > 5) 0 else if (count > 1) 1 else -1 }) { branch ->
				Element("p") { Text(if (branch == 0) "huge" else "big") }
			}
		}
		assertEquals("<p>2</p><ul><li>a4</li><li>b4</li></ul><p>big</p>", html)
	}

	@Test
	fun rendersConcurrentlyLikeSequentially() {
		val expected = renderToString { Page(7) }
		val pool = Executors.newFixedThreadPool(8)
		try {
			val results = pool.invokeAll(List(64) { Callable { renderToString { Page(7) } } }).map { it.get() }
			assertEquals(List(64) { expected }, results)
		} finally {
			pool.shutdown()
		}
	}
}

/** Shared by every render, the concurrent ones must not subscribe to it. */
private val title by derived { "page" }

context(_: Ui)
private fun Page(size: Int) {
	var count by state(0)
	count += size
	Element("main", { attr("class") { "c$count" } }) {
		Each({ List(size * 20) { it } }) { index -> Element("p") { Text { "$title ${index()}" } } }
	}
}
