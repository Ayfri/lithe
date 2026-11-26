package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EffectsTest : ExampleTest("examples/features/effects") {
	private fun Page.log() = string("(() => { const log = document.body.dataset.log ?? ''; document.body.dataset.log = ''; return log })()")

	@Test
	fun effectsRunAndCleanUpWithTheirComponent() = page {
		assertEquals("", log())
		click("#toggle")
		assertEquals("mount 300;run a;second mount;", log())
		frame()
		assertEquals("120", text("#width"))
		eval("new Promise(done => setTimeout(() => done(true), 100))")
		frame()
		assertTrue(text("#ticks")!!.toInt() > 2, "the interval of mount ticks")

		click("#query")
		assertEquals("clean a;run aa;", log())
		click("#toggle")
		assertEquals(setOf("unmount", "clean aa", "box gone", ""), log()!!.split(';').toSet())
		/** A cleared interval can't write to the state of a component that left. */
		click("#toggle")
		assertEquals("mount 300;run aa;second mount;", log())
	}
}
