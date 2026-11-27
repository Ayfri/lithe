package io.github.ayfri.lithe.e2e

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals

class EventsTest : ExampleTest("examples/features/events") {
	private fun Page.press(key: String) {
		eval("dispatchEvent(new KeyboardEvent('keydown', { key: ${quote(key)} }))")
		frame()
	}

	@Test
	fun eventsRunTheirHandlers() = page {
		click("#measure")
		assertEquals("Width: ${string("String(innerWidth)")}", text("#width"))
		click("#top")
		assertEquals("40", string("String(scrollY)"))
		eval("scrollTo(0, 15)")
		frame()
		assertEquals("Scroll: 15", text("#scroll"))
		eval("document.dispatchEvent(new Event('visibilitychange'))")
		frame()
		assertEquals("changed;", text("#visibility"))

		press("a")
		assertEquals("Keys: a", text("#keys"))
		/** The listener leaves with its component, and comes back with the next one. */
		click("#listen")
		press("b")
		assertEquals("Keys: a", text("#keys"))
		click("#listen")
		press("c")
		assertEquals("Keys: ac", text("#keys"))

		eval("document.querySelector('#field').dispatchEvent(new CustomEvent('item-picked', { bubbles: true, detail: 'a' }))")
		frame()
		assertEquals("Picked: a", text("#picked"))

		/** A tab that isn't in front moves the focus without sending the events. */
		send("Emulation.setFocusEmulationEnabled", buildJsonObject { put("enabled", true) })
		eval("document.querySelector('#field').focus()")
		frame()
		assertEquals("Focus inside: true", text("#inside"))
		eval("document.querySelector('#field').blur()")
		frame()
		assertEquals("Focus inside: false", text("#inside"))
	}
}
