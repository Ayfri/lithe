package io.github.ayfri.lithe

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class JsonScriptTest {
	private fun script(type: String?, content: String) = renderPage { RawElement("script", { type?.let { attr("type", it) } }) { content } }.body

	/** `<!--<script>` would make the parser read the rest of the page as script, and `</script` would end the element early. */
	@Test
	fun dataThatWouldBreakOutOfAJsonScriptIsWrittenWithEscapes() {
		val data = "{\"a\":\"<!--<script>\",\"b\":\"</script>\"}"
		val written = "{\"a\":\"\\u003c!--\\u003cscript>\",\"b\":\"\\u003c/script>\"}"
		for (type in listOf("application/ld+json", " Application/JSON; charset=utf-8", "ImportMap", "speculationrules")) {
			assertEquals("<script type=\"$type\">$written</script>", script(type, data))
		}
	}

	/** A constant data script of `<head>` is recognised by its text while hydrating, so what breaks nothing is written as it is. */
	@Test
	fun harmlessJsonKeepsItsText() {
		val data = "{\"a\":\"<b>\",\"c\":\"<!-- x --> <script>\"}"
		assertEquals("<script type=\"application/ld+json\">$data</script>", script("application/ld+json", data))
	}

	/** A regex that looked for `-->` after each `<!--` took quadratic time, 43 s on these. */
	@Test
	fun aLongScriptIsCheckedInLinearTime() {
		val content = "<!--".repeat(25_000)
		val time = measureTime {
			assertEquals("<script>$content</script>", script(null, content))
			assertFailsWith<IllegalArgumentException> { script(null, "$content<script>") }
		}
		assertTrue(time < 5.seconds, "$time")
	}

	@Test
	fun aScriptThatRunsIsRefusedInstead() {
		for (content in listOf("let a = '<!--<script>'", "let a = '</script>'")) {
			assertFailsWith<IllegalArgumentException> { script(null, content) }
			assertFailsWith<IllegalArgumentException> { script("module", content) }
		}
		assertEquals("<script>if (a <!--b) c()</script>", script(null, "if (a <!--b) c()"))
	}
}
