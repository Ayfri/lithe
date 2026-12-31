package io.github.ayfri.lithe

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RoutesTest {
	@Test
	fun aPatternNamesItsSegmentsAndMatchesWholePaths() {
		assertNotNull(matchRoute("/", "/"))
		assertNotNull(matchRoute("/about", "/about/"))
		assertEquals("a", matchRoute("/blog/:slug", "/blog/a")?.get("slug"))
		val post = assertNotNull(matchRoute("/:user/posts/:id", "/u/posts/7"))
		assertEquals("u", post["user"])
		assertEquals("7", post["id"])
		assertNull(post["slug"])
		assertEquals("y", matchRoute("/:a/:a", "/x/y")?.get("a"))
		for (path in listOf("/", "/blog", "/blog/a/b", "/news/a")) assertNull(matchRoute("/blog/:slug", path), path)
	}

	@Test
	fun aStarTakesTheRestOfThePath() {
		assertEquals("a/b", matchRoute("/docs/*", "/docs/a/b")?.get("*"))
		assertEquals("", matchRoute("/docs/*", "/docs")?.get("*"))
		assertNull(matchRoute("/docs/*", "/other/a"))
	}

	/** The browser gives an encoded path, whatever the pattern is written with. */
	@Test
	fun aLiteralSegmentMatchesItsEncodedForm() {
		assertNotNull(matchRoute("/à-propos", "/%C3%A0-propos"))
		assertNotNull(matchRoute("/a b", "/a%20b"))
		assertNotNull(matchRoute("/a%20b", "/a%20b"))
		assertNull(matchRoute("/a%2520b", "/a%20b"))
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
