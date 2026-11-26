package io.github.ayfri.lithe

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ValuesTest {
	@Test
	fun nullRendersNothingAndNumbersPrintLikeInTheBrowser() {
		val cases = mapOf<Any?, String>(
			null to "", 30.0 to "30", 0.3 * 100 to "30", 0.1 + 0.2 to "0.30000000000000004", -0.0 to "0", 1e7 to "10000000", 1.5e-7 to "1.5e-7",
			1e21 to "1e+21", 0.1f to "0.1", Double.NaN to "NaN", Double.NEGATIVE_INFINITY to "-Infinity", 42 to "42", true to "true",
		)
		for ((value, expected) in cases) assertEquals(expected, textOf(value), "$value")
	}

	@Test
	fun booleansToggleAttributesAndNullRemovesThem() {
		assertEquals(
			"<input disabled data-n=\"1\">",
			renderToString { Element("input", { attrValue("disabled") { true }; attrValue("readonly") { false }; attrValue("title") { null }; attrValue("data-n") { 1 } }) },
		)
	}

	@Test
	fun spaceListsDropNullAndBlankEntries() {
		assertEquals("primary active lg", spaced("primary", "active" on true, "disabled" on false, null, " ", "lg"))
		assertEquals("btn primary lg", spaced("  btn \n primary ", "lg "))
	}

	@Test
	fun stylesJoinPairsMapsAndStaticDeclarations() {
		val styles = mapOf("margin" to "0", "color" to null)
		assertEquals(
			"color:#333;font-size:14px;background:red;--gap:8px",
			joinStyles(styleEntry("color", "#333"), styleEntry("font-size", "14px"), styleEntry("background" to "red"), styleEntry("--gap", "8px")),
		)
		assertEquals("a:1;margin:0", joinStyles("a:1; ", styleEntry("styles", styles), styleEntry("x", null)))
		assertNull(joinStyles(null, ""))
	}

	@Test
	fun spreadAttributesKeepTheirOrderAndSkipNull() {
		val extra = mapOf("type" to "email", "hidden" to null)
		assertEquals(
			"<input class=\"a\" type=\"text\">",
			renderToString { Element("input", { attributes { buildMap { put("class", "a"); putAll(extra); put("type", "text") } } }) },
		)
	}

	@Test
	fun commentsAndRawContentAreWrittenAsTheyAre() {
		assertEquals(
			"<!-- c --><div id=\"x\"><b>&amp;</b></div><script>a<b</script>",
			renderToString {
				Comment(" c ")
				RawElement("div", { attr("id", "x") }) { "<b>&amp;</b>" }
				RawElement("script") { "a<b" }
			},
		)
	}

	@Test
	fun stateAndBoundPropsReadBackWhatWasWritten() {
		var reported = 0
		val html = renderToString {
			var count by state(1)
			var parent by state(5)
			var bound by bindable({ parent }) { { value: Int -> reported = value; parent = value } }
			count++
			bound += 2
			Text("$count $bound")
		}
		assertEquals("2 7", html)
		assertEquals(7, reported)
	}
}
