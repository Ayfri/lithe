package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class RoutesTest : ExampleTest("examples/features/routes") {
	private fun Page.location() = string("location.pathname")

	@Test
	fun linksMoveBetweenRoutesWithoutLoadingThePageAgain() = page {
		eval("window.__loaded = true")
		assertEquals("Home", text("#page"))
		click("#post")
		assertEquals("Post hello you", text("#page"))
		assertEquals("/blog/hello%20you", location())
		assertEquals("/blog/hello%20you", text("#path"))
		/** The same document: what the page set before the move is still there. */
		assertEquals("true", string("String(window.__loaded)"))
		click("#write")
		assertEquals("Post written", text("#page"))
		assertEquals("/blog/written", location())
		eval("history.back()")
		frame()
		assertEquals("Post hello you", text("#page"))
		eval("history.back()")
		frame()
		assertEquals("Home", text("#page"))
	}

	@Test
	fun theRestOfAPathAndAnUnknownOneHaveTheirPage() = page {
		eval("navigation.navigate('/docs/a/b%20c')")
		frame()
		assertEquals("Docs a/b c", text("#page"))
		eval("navigation.navigate('/nowhere')")
		frame()
		assertEquals("Not found", text("#page"))
	}

	/** The host answers a route with the page of `/`, whose client is linked from the root, so it loads at any depth and shows the route. */
	@Test
	fun aRouteLoadedOnItsOwnHydratesAndShowsItsPage() = page {
		navigate(string("location.origin") + "/blog/deep")
		assertEquals("Post deep", text("#page"))
	}

	/** Intercepting `pushState` or `replaceState` would scroll to the top and take the focus, which they never do on their own. */
	@Test
	fun theHistoryApiMovesTheRouteAndLeavesScrollAndFocusAlone() = page {
		eval("document.body.style.height = '5000px'; scrollTo(0, 1500); document.querySelector('#write').focus({ preventScroll: true })")
		fun place() = string("Math.round(scrollY) + ' ' + document.activeElement.id")
		for (move in listOf("replaceState", "pushState")) {
			eval("history.$move(null, '', '/blog/$move')")
			frame()
			assertEquals("Post $move", text("#page"))
			assertEquals("1500 write", place(), move)
		}
	}

	/** A GET form loads its page, so it reaches a server, while every kind of link still moves within the page, one inside a form included. */
	@Test
	fun aGetFormLoadsItsPageAndLinksDoNot() = page {
		eval(
			"""
			document.body.insertAdjacentHTML('beforeend', '<svg><a href="/blog/svg"><text y="20">svg</text></a></svg><map><area id="area" href="/blog/area"></map>'
				+ '<form action="/blog/form"><a id="inside" href="/blog/inside">inside</a><button id="send">Send</button></form>');
			window.__loaded = true
			""",
		)
		val links = mapOf(
			"svg" to "document.querySelector('svg a').dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }))",
			"area" to "area.click()",
			"inside" to "inside.click()",
		)
		for ((post, click) in links) {
			eval(click)
			frame()
			assertEquals("Post $post", text("#page"))
		}
		assertEquals("true", string("String(window.__loaded)"))
		loads { eval("send.click()") }
		assertEquals("undefined", string("typeof window.__loaded"))
		assertEquals("Post form", text("#page"))
	}

	@Test
	fun aMoveToTheCurrentUrlReplacesItsEntry() = page {
		fun entries() = string("String(navigation.entries().length)")!!.toInt()
		click("#post")
		val moved = entries()
		click("#again")
		assertEquals(moved, entries())
		/** The URL encodes the accent, so the route never equals what is written, which is still the same place. */
		click("#accent")
		click("#accent")
		assertEquals("/blog/%C3%A0", location())
		assertEquals(moved + 1, entries())
		/** A state is kept in an entry of its own. */
		click("#state")
		click("#state")
		assertEquals(moved + 3, entries())
	}

	@Test
	fun theStateOfAMoveComesBackWithItsEntry() = page {
		click("#state")
		assertEquals("State 2", text("#page"))
		click("#home")
		assertEquals("Home", text("#page"))
		eval("history.back()")
		frame()
		assertEquals("State 2", text("#page"))
	}
}
