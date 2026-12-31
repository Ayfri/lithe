package io.github.ayfri.lithe.e2e

import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class IslandsTest : ExampleTest("examples/features/islands") {
	@Test
	fun onlyTheComponentsThatNeedTheBrowserAreHydrated() = page {
		assertEquals("Clicks: 2", text("#first"))
		assertEquals("Count: 0", text("#second"))
		click("#first")
		click("#first")
		click("#second")
		assertEquals("Clicks: 4", text("#first"))
		assertEquals("Count: 1", text("#second"))
	}

	@Test
	fun propsCrossAsDataWhateverTheirType() = page {
		/** A list of classes, text that could end the comment that holds it included, and a nullable class. */
		assertEquals("Ana gave 5", text(".review"))
		assertEquals("Featured: Ana", text(".featured"))
		/** An enum, a `Long` that a JavaScript number can't hold exactly, a list inside a class and a map. */
		assertEquals("High 9007199254740993 fast+kind", text(".detail"))
		assertEquals("a=1,b=2", text(".counts"))
		assertEquals(
			"Keys(ints={1=9007199254740993, 2=null}, longs={9007199254740993=[-9007199254740993, 1]}, shorts={3=4}, bytes={5=6}, " +
				"booleans={true=0.5, false=1.5}, doubles={2.5=3.5}, floats={4.5=true}, chars={a=b}, levels={High=7}, " +
				"unsigned={4000000000=18446744073709551615}) true",
			text(".keys"),
		)
		click("#quote button")
		assertEquals("Bo --> <b> gave 4", text(".review"))
		/** What the server left out because it is the default comes back as the default. */
		assertEquals("Low 0 ", text(".detail"))
	}

	@Test
	fun markupThePageGivesAnIslandStaysHtmlOfThePage() = page {
		assertEquals("Markup of the page, 2 reviews ★★★", text("#panel .static"))
		click("#panel button")
		/** The island didn't render the footer on the server, the page holds it in a template. */
		assertEquals("Footer of the page", text("#panel .footer"))
		click("#panel button")
		assertEquals("Markup of the page, 2 reviews ★★★", text("#panel .static"))
	}

	/** The server wrote its head elements like those of the other islands, so hydration takes them over and the script doesn't run again. */
	@Test
	fun anIslandThatRendersNoNodeTakesOverItsHeadElements() = page {
		assertEquals("1 1", string("window.__silent + ' ' + [...document.head.querySelectorAll('script')].filter(it => it.text.includes('__silent')).length"))
	}

	@Test
	fun theClientHoldsTheCodeOfTheIslandsOnly() = page {
		val client = Site.of("examples/features/islands").dist.resolve("app.mjs").readText()
		for (text in listOf("Never hydrated", "Static footer", "This page is written once", "Markup of the page", "Footer of the page")) {
			assertFalse(text in client, "`$text` is never hydrated")
		}
	}
}
