package io.github.ayfri.lithe.e2e

import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** An island of a page rendered at build time that mounts a Compose composable and a composable tag. */
class ComposeIslandsTest : ExampleTest("examples/features/composeislands") {
	/** What the browser adds to the empty host and to the host of the composable tag. */
	private val composed = listOf("added <button>", "added <span>")

	@Test
	fun anIslandMountsComposeAndFollowsItsOwnState() = page(hydrationChanges = composed, hydratedText = null) {
		assertEquals("Lithe 4", text("#lithe"))
		assertEquals("Compose 0", text("#compose"))
		assertEquals("Compose reads 4", text("#shown"))
		click("#compose")
		assertEquals("Compose 1", text("#compose"))
		click("#lithe")
		frame()
		assertEquals("Lithe 5", text("#lithe"))
		assertEquals("Compose reads 5", text("#shown"), "the composable tag follows the state of the island")
		assertEquals("Compose 1", text("#compose"), "what the composable remembers stays")
	}

	@Test
	fun theStaticPartsOfThePageShipNothing() = page(hydrationChanges = composed, hydratedText = null) {
		val client = Site.of("examples/features/composeislands").dist.resolve("app.mjs").readText()
		assertFalse("Written once at build time" in client)
	}
}
