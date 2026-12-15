package io.github.ayfri.lithe.e2e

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
}
