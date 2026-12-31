package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

/** The moves of a page with a route and `@await`s, apart from `routes` so that one stays the size of routing alone. */
class MovesTest : ExampleTest("examples/features/moves") {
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
		assertEquals("/blog/%C3%A0", string("location.pathname"))
		assertEquals(moved + 1, entries())
		/** A state is kept in an entry of its own. */
		click("#state")
		click("#state")
		assertEquals(moved + 3, entries())
	}

	/** The browser scrolls to a place once it is there, so the `@await`s a move starts, nested ones included, are waited for. */
	@Test
	fun aMoveIsScrolledOnceItsAwaitsShowedTheirPage() = page {
		fun scroll() = string("String(Math.round(scrollY))")
		fun answer() {
			eval("answer('x')")
			frame()
		}
		eval("document.body.style.height = '5000px'; scrollTo(0, 1500)")
		click("#slow")
		frame()
		/** A new place starts at its top at once. */
		assertEquals("0", scroll())
		eval("document.body.style.height = ''")
		answer()
		answer()
		eval("scrollTo(0, 1200)")
		click("#home")
		frame()
		assertEquals("false", string("String(navigation.transition != null)"))
		eval("history.back()")
		frame()
		assertEquals("0", scroll())
		answer()
		assertEquals("0", scroll())
		answer()
		assertEquals("1200", scroll())
		click("#home")
		click("#to-mark")
		frame()
		answer()
		answer()
		assertEquals("0", string("String(Math.round(document.querySelector('#mark').getBoundingClientRect().top))"))
	}

	/** A load that never ends holds the scroll and the focus for three seconds at most, and a new move takes over at once. */
	@Test
	fun aLoadThatNeverEndsHoldsAMoveForAWhileOnly() = page {
		fun moving() = string("String(navigation.transition != null)")
		click("#slow")
		frame()
		assertEquals("true", moving())
		click("#home")
		frame()
		assertEquals("false", moving())
		click("#slow")
		eval("new Promise(done => setTimeout(done, 3500))")
		assertEquals("false", moving())
	}

	/** A load that starts once a move is over, here after a `pushState`, has nothing left to scroll, which it must survive. */
	@Test
	fun aLoadStartedAfterAMoveIsOverStillShows() = page {
		click("#post")
		frame()
		eval("history.pushState(null, '', '/slow')")
		frame()
		eval("answer('a')")
		frame()
		eval("answer('b')")
		frame()
		assertEquals("a b", text("main div"))
	}
}
