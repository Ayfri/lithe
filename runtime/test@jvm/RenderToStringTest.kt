package io.github.ayfri.lithe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class RenderToStringTest {
	@Test
	fun keepsAttributeOrderAndRendersNullAndEmptyValues() {
		val html = renderToString {
			Element("button", { attr("type", "button"); attr("title", null); attr("disabled", "") }) {}
		}
		assertEquals("""<button type="button" disabled></button>""", html)
	}

	@Test
	fun escapesTextAndAttributesDifferently() {
		val html = renderToString {
			Element("p", { attr("title", "x\"<&") }) { Text("a < b & \"c\" > d") }
		}
		assertEquals("""<p title="x&quot;<&amp;">a &lt; b &amp; "c" > d</p>""", html)
	}

	@Test
	fun writesVoidElementsWithoutClosingTag() {
		val html = renderToString {
			Element("br", {}) {}
			Element("img", { attr("src", "a"); attr("alt", "") }) {}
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
			Element("ul", {}) {
				Element("li", {}) { Text("a") }
				Element("li", {}) { Element("b", {}) { Text("b") } }
			}
		}
		assertEquals("<ul><li>a</li><li><b>b</b></li></ul>", html)
	}

	@Test
	fun mergesAdjacentTextsAndSkipsEmptyOnes() {
		val html = renderToString {
			Element("p", {}) {
				Text("a")
				Text("")
				Text("b")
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
			Element("script", {}) { Text("if (a < b && c) {}") }
			Element("style", {}) { Text("a > b { }") }
		}
		assertEquals("<script>if (a < b && c) {}</script><style>a > b { }</style>", html)
	}

	@Test
	fun refusesRawTextContainingItsOwnEndTag() {
		assertFailsWith<IllegalArgumentException> { renderToString { Element("style", {}) { Text("a{}</STYLE><script>x</script>") } } }
		assertFailsWith<IllegalArgumentException> { renderToString { Element("script", {}) { Text("</script") } } }
	}

	@Test
	fun escapesCarriageReturnsInTextAndAttributes() {
		val html = renderToString { Element("p", { attr("title", "a\r\nb") }) { Text("c\r\nd") } }
		assertEquals("<p title=\"a&#13;\nb\">c&#13;\nd</p>", html)
	}

	@Test
	fun doublesTheNewlineTheParserDropsAfterPreAndTextarea() {
		val html = renderToString {
			Element("pre", {}) { Text("\nx") }
			Element("textarea", {}) { Text("y") }
			Element("pre", {}) { Element("b", {}) { Text("\nz") } }
		}
		assertEquals("<pre>\n\nx</pre><textarea>y</textarea><pre><b>\nz</b></pre>", html)
	}

	@Test
	fun rendersCurrentStateAndControlFlowWithoutARunningRecomposer() {
		val items = listOf("a", "b")
		val html = renderToString {
			var count by remember { mutableIntStateOf(1) }
			count += 1
			Element("ul", {}) { for (item in items) Element("li", {}) { Text("$item$count") } }
			if (count > 1) Element("p", {}) { Text("big") }
			if (count > 5) Element("p", {}) { Text("huge") }
		}
		assertEquals("<ul><li>a2</li><li>b2</li></ul><p>big</p>", html)
	}

	@Test
	fun neverRunsLaunchedEffects() {
		var ran = false
		renderToString { LaunchedEffect(Unit) { ran = true } }
		Thread.sleep(50)
		assertFalse(ran)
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

@Composable
private fun Page(size: Int) {
	var count by remember { mutableIntStateOf(0) }
	count += size
	Element("main", { attr("class", "c$count") }) {
		for (index in 0 until size) Element("p", { attr("id", "p$index") }) { Text("$index/$count") }
		if (count % 2 == 1) Text("odd")
	}
}
