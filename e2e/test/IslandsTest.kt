package io.github.ayfri.lithe.e2e

import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class IslandsTest : ExampleTest("examples/features/islands") {
	/**
	 * The `@try` of `Guarded` throws while its island hydrates, after its content adopted the server's paragraph and added the one it lacks, so both go
	 * and the fallback is built anew.
	 */
	private fun islands(test: Page.() -> Unit) = page(
		hydrationChanges = listOf("added <p>", "removed <p>", "removed <p>", "removed #comment", "removed #comment", "added <p>"),
		replacedNodes = listOf("#comment", "<p>", "#text", "#comment"),
		test = test,
	)

	@Test
	fun onlyTheComponentsThatNeedTheBrowserAreHydrated() = islands {
		assertEquals("Clicks: 2", text("#first"))
		assertEquals("Count: 0", text("#second"))
		click("#first")
		click("#first")
		click("#second")
		assertEquals("Clicks: 4", text("#first"))
		assertEquals("Count: 1", text("#second"))
	}

	@Test
	fun propsCrossAsDataWhateverTheirType() = islands {
		/** A list of classes, text that could end the comment that holds it included, and a nullable class. */
		assertEquals("Ana gave 5", text(".review"))
		assertEquals("Featured: Ana", text(".featured"))
		/** An enum, a `Long` that a JavaScript number can't hold exactly, a list inside a class and a map. */
		assertEquals("High 9007199254740993 fast+kind", text(".detail"))
		assertEquals("a=1,b=2", text(".counts"))
		/** `NaN` and the infinities, which JSON has no number for, as a `Double` and in a list. */
		assertEquals("true -Infinity", text(".numbers"))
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
	fun markupThePageGivesAnIslandStaysHtmlOfThePage() = islands {
		assertEquals("Markup of the page, 2 reviews ★★★", text("#panel .static"))
		click("#panel button")
		/** The island didn't render the footer on the server, the page holds it in a template. */
		assertEquals("Footer of the page", text("#panel .footer"))
		click("#panel button")
		assertEquals("Markup of the page, 2 reviews ★★★", text("#panel .static"))
	}

	/** The static part and the markup given to an island draw ids apart from those of the islands, which hydration writes no attribute of. */
	@Test
	fun idsStayApartBetweenThePageAndItsIslands() = islands {
		val all = "Static=_s1 Clicks=_1 Count=_2 Given=_s2"
		assertEquals(all, fields())
		click("#panel button")
		assertEquals("Static=_s1 Clicks=_1 Count=_2", fields())
		click("#panel button")
		assertEquals(all, fields())
	}

	/** The server wrote its head elements like those of the other islands, so hydration takes them over and the script doesn't run again. */
	@Test
	fun anIslandThatRendersNoNodeTakesOverItsHeadElements() = islands {
		assertEquals("1 1", string("window.__silent + ' ' + [...document.head.querySelectorAll('script')].filter(it => it.text.includes('__silent')).length"))
	}

	@Test
	fun aBoundaryInAnIslandShowsItsFallbackAndTheRestOfTheIsland() = islands {
		assertEquals("Caught|after", string("[...document.querySelectorAll('#guarded p')].map(node => node.textContent).join('|')"))
		click("#guarded button")
		assertEquals("1", text("#guarded button"))
	}

	@Test
	fun theClientHoldsTheCodeOfTheIslandsOnly() = islands {
		val client = Site.of("examples/features/islands").dist.resolve("app.mjs").readText()
		for (text in listOf("Never hydrated", "Static footer", "This page is written once", "Markup of the page", "Footer of the page")) {
			assertFalse(text in client, "`$text` is never hydrated")
		}
	}
}
