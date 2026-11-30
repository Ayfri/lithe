package io.github.ayfri.lithe

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RoutesTest {
	@Test
	fun aPatternNamesItsSegmentsAndMatchesWholePaths() {
		assertEquals(emptyMap(), matchRoute("/", "/"))
		assertEquals(emptyMap(), matchRoute("/about", "/about/"))
		assertEquals(mapOf("slug" to "a"), matchRoute("/blog/:slug", "/blog/a"))
		assertEquals(mapOf("user" to "u", "id" to "7"), matchRoute("/:user/posts/:id", "/u/posts/7"))
		for (path in listOf("/", "/blog", "/blog/a/b", "/news/a")) assertNull(matchRoute("/blog/:slug", path), path)
	}

	@Test
	fun aStarTakesTheRestOfThePath() {
		assertEquals(mapOf("*" to "a/b"), matchRoute("/docs/*", "/docs/a/b"))
		assertEquals(mapOf("*" to ""), matchRoute("/docs/*", "/docs"))
		assertNull(matchRoute("/docs/*", "/other/a"))
	}

	@Test
	fun aCapturedValueIsDecoded() {
		assertEquals("hello you", matchRoute("/blog/:slug", "/blog/hello%20you")?.get("slug"))
		assertEquals("é€", matchRoute("/:word", "/%C3%A9%E2%82%AC")?.get("word"))
		assertEquals("100%", matchRoute("/:value", "/100%")?.get("value"))
		assertEquals("%zz", matchRoute("/:value", "/%zz")?.get("value"))
		assertEquals("a+b", matchRoute("/:value", "/a+b")?.get("value"))
	}
}
