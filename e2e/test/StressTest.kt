package io.github.ayfri.lithe.e2e

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Orders of changes a page rarely makes: several writes in one handler, rows that move, leave or come back while their effects and loads run, cleanups
 * that write the state of their parent, an effect failing inside `@try`. The effects of the rows change the page as it hydrates, so its text isn't checked.
 */
class StressTest : ExampleTest("examples/features/stress") {
	private fun Page.texts(selector: String) = string("[...document.querySelectorAll('$selector')].map(node => node.textContent).join('|')")

	/** The entries the components logged since the last call. */
	private fun Page.log(): List<String> =
		string("(() => { const log = document.body.dataset.log ?? ''; document.body.dataset.log = ''; return log })()")!!.split(';').filter { it.isNotEmpty() }

	private fun Page.answer(id: Int, name: String) {
		eval("answer($id, ${quote(name)})")
		frame()
	}

	private fun List<String>.mounts() = filter { it.startsWith("mount ") || it.startsWith("unmount ") }

	@Test
	fun rowsMountOnceMoveWithoutRunningAgainAndLeaveOnce() = page(hydrationChanges = null, hydratedText = null) {
		val start = log()
		for (id in 1..3) assertEquals(1, start.count { it == "mount $id" }, "$start")
		assertEquals("1 2|2 2|3 2", texts("#rows .row"))
		eval("window.rowNodes = [...document.querySelectorAll('#rows .row')]")

		click("#reverse")
		assertEquals(emptyList(), log())
		assertEquals("3 2|2 2|1 2", texts("#rows .row"))
		assertEquals("true", string("String([...document.querySelectorAll('#rows .row')].every(node => window.rowNodes.includes(node)))"))

		/** Added, removed and reversed in one handler: the page only sees the last list. */
		click("#churn")
		assertEquals(emptyList(), log())
		assertEquals("1 2|2 2|3 2", texts("#rows .row"))

		click("#drop")
		assertEquals(listOf("clean 1", "unmount 1"), log().sorted())
		assertEquals("1", text("#removed"))
		assertEquals("2 2|3 2", texts("#rows .row"))

		click("#grow")
		assertEquals(listOf("mount 4"), log().mounts())
		assertEquals("2 2|3 2|4 2", texts("#rows .row"))

		repeat(3) { click("#drop") }
		assertEquals(listOf("unmount 2", "unmount 3", "unmount 4"), log().mounts().sorted())
		assertEquals("4", text("#removed"))
		assertEquals("empty", texts("#rows li"))
	}

	private fun Page.press(key: String) {
		eval("window.dispatchEvent(new KeyboardEvent('keydown', { key: ${quote(key)} }))")
		frame()
	}

	/** A component that leaves takes its `<head>` elements, the title of `App` showing again, its window listener and the cleanup of its `@mount`. */
	@Test
	fun blocksOnlyFollowTheLastValueOfAHandler() = page(hydrationChanges = null, hydratedText = null) {
		assertEquals("headed", string("document.title"))
		log()
		click("#flip")
		assertEquals(emptyList(), log())
		click("#toggle")
		assertEquals(listOf("element gone", "unmount if"), log().sorted())
		assertEquals("Lithe - Stress", string("document.title"))
		press("a")
		assertEquals(emptyList(), log())
		click("#toggle")
		assertEquals(listOf("element mount", "mount if"), log().sorted())
		assertEquals("headed", string("document.title"))
		press("b")
		assertEquals(listOf("key b"), log())
		click("#rekey")
		assertEquals(listOf("unmount key0", "mount key2"), log())
		assertEquals("if|key2", texts(".probe"))
	}

	@Test
	fun rawHtmlSwapsAndAWrittenDerivedValueHoldsUntilItsSourceChanges() = page(hydrationChanges = null, hydratedText = null) {
		assertEquals("<b>one</b>", string("document.querySelector('#html').innerHTML"))
		click("#rehtml")
		assertEquals("<i>two</i> three", string("document.querySelector('#html').innerHTML"))
		click("#rehtml")
		assertEquals("<b>one</b>", string("document.querySelector('#html').innerHTML"))

		assertEquals("1", text("#picked"))
		click("#pick")
		assertEquals("99", text("#picked"))
		click("#reverse")
		assertEquals("3", text("#picked"))
	}

	@Test
	fun anEffectThatFailsAfterAnUpdateShowsTheFallbackUntilARetry() = page(hydrationChanges = null, hydratedText = null) {
		assertEquals("fine 1", text("#fragile"))
		click("#break")
		assertEquals("broken after 1 runs", text("#caught"))
		assertEquals(null, text("#fragile"))
		click("#fix")
		click("#retry")
		assertEquals("fine 1", text("#fragile"))
		assertEquals(null, text("#caught"))
	}

	@Test
	fun aBindingAndLoadsThatAnswerAfterTheirRowsMovedOrLeft() = page(hydrationChanges = null, hydratedText = null) {
		type("#text", "xyz")
		assertEquals("xyz3", text("#echo"))

		assertEquals("10:built 10|11:built 11", texts("#loads li"))
		click("#swap")
		assertEquals("11:built 11|10:built 10", texts("#loads li"))
		answer(10, "ten")
		assertEquals("11:built 11|10:ten", texts("#loads li"))
		click("#forget")
		assertEquals("10:ten", texts("#loads li"))
		/** The load of a row that left answers into nothing. */
		answer(11, "late")
		assertEquals("10:ten", texts("#loads li"))
	}

	@Test
	fun newRowsAreBuiltInTheirOrder() = page(hydrationChanges = null, hydratedText = null) {
		log()
		click("#refill")
		assertEquals("1 2|2 2|3 2|20 2|21 2|22 2", texts("#rows .row"))
		assertEquals(listOf("mount 20", "mount 21", "mount 22"), log().mounts())
	}

	@Test
	fun anyChangeOfAKeyedListShowsItsItemsInOrderAndKeepsTheirRows() = page(hydrationChanges = null, hydratedText = null) {
		val random = Random(7)
		repeat(60) {
			val wanted = (1..9).shuffled(random).take(1 + random.nextInt(9))
			/** Counts the rows of a kept item that are a new element. */
			val rebuilt = string(
				"(() => { const rows = () => new Map([...document.querySelectorAll('#rows .row')].map(row => [row.dataset.id, row])); const before = rows(); " +
					"const order = document.querySelector('#order'); order.value = '${wanted.joinToString(",")}'; order.dispatchEvent(new Event('change')); " +
					"return new Promise(done => requestAnimationFrame(() => { const after = [...rows()]; " +
					"done(after.map(([id]) => id).join(',') + ' ' + after.filter(([id, row]) => before.has(id) && before.get(id) !== row).length) })) })()",
			)
			assertEquals("${wanted.joinToString(",")} 0", rebuilt)
		}
	}

	@Test
	fun aListenerAddedByAnUpdateIgnoresTheEventThatCausedIt() = page(hydrationChanges = null, hydratedText = null) {
		mouseClick("#menu-open")
		assertEquals("Menu shown, a click anywhere closes it.", text("#menu"))
		mouseClick("#confirmed")
		assertEquals(null, text("#menu"))
		/** A button pressed with the keyboard clicks itself, which is the same case. */
		eval("document.querySelector('#menu-open').focus()")
		press("Enter", 13, "\r")
		assertEquals("Menu shown, a click anywhere closes it.", text("#menu"))

		eval("document.querySelector('#ask').focus()")
		press("Enter", 13, "\r")
		assertEquals("0", text("#confirmed"))
		press("Enter", 13, "\r")
		assertEquals("1", text("#confirmed"))

		/** A listener the hydration added hears what the browser delivers after it, however old. */
		eval("document.body.dispatchEvent(__early)")
		frame()
		assertEquals("1", text("#early"))
	}

	/** The time of an event tells nothing once the event that caused the update is through: it may come from another document, or be dispatched again. */
	@Test
	fun aListenerHearsAnOlderEventOnceTheUpdateThatAddedItIsOver() = page(hydrationChanges = null, hydratedText = null) {
		eval("window.__old = new KeyboardEvent('keydown', { key: 'Enter', bubbles: true })")
		eval("document.querySelector('#ask').focus()")
		press("Enter", 13, "\r")
		for (heard in 1..2) {
			eval("document.body.dispatchEvent(__old)")
			frame()
			assertEquals("$heard", text("#confirmed"))
		}
	}

	@Test
	fun linksStayInThePageOnceTheFirstComponentFollowingTheRouteLeft() = page(hydrationChanges = null, hydratedText = null) {
		eval("window.__loaded = true")
		click("#unfollow")
		click("#away")
		assertEquals("true", string("String(window.__loaded)"))
		assertEquals("/away", text(".follower"))
	}

	@Test
	fun aFunctionGivenToTwoListenersIsHeardByBoth() = page(hydrationChanges = null, hydratedText = null) {
		press("a", 65)
		assertEquals("2", text("#heard"))
		click("#one")
		press("a", 65)
		assertEquals("3", text("#heard"))
	}
}
