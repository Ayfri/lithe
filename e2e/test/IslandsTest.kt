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
		click("#quote button")
		assertEquals("Bo --> <b> gave 4", text(".review"))
	}

	@Test
	fun theClientHoldsTheCodeOfTheIslandsOnly() = page {
		val client = Site.of("examples/features/islands").dist.resolve("app.mjs").readText()
		for (text in listOf("Never hydrated", "Static footer", "This page is written once")) assertFalse(text in client, "`$text` is never hydrated")
	}
}
