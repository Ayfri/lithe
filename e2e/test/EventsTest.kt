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
	fun eventsRunTheirHandlers() = page(hydratedText = null) {
		/** The server renders 0 for what only the browser knows, see the golden file, and the page takes the real values. */
		frame()
		assertEquals("Width: ${string("String(innerWidth)")}", text("#width"))
		assertEquals("Body height: ${string("String(document.body.clientHeight)")}", text("#tall"))
		eval("document.body.style.paddingBottom = '40px'")
		frame()
		assertEquals("Body height: ${string("String(document.body.clientHeight)")}", text("#tall"))
		assertEquals("Hidden: false", text("#hidden"))
		eval("Object.defineProperty(document, 'hidden', { configurable: true, get: () => true })")
		click("#top")
		assertEquals("40", string("String(scrollY)"))
		eval("scrollTo(0, 15)")
		frame()
		assertEquals("Scroll: 15", text("#scroll"))
		eval("document.dispatchEvent(new Event('visibilitychange'))")
		frame()
		assertEquals("changed;", text("#visibility"))
		assertEquals("Hidden: true", text("#hidden"))

		press("a")
		assertEquals("Keys: a", text("#keys"))
		/** The listener leaves with its component, and comes back with the next one. */
		click("#listen")
		press("b")
		assertEquals("Keys: a", text("#keys"))
		click("#listen")
		press("c")
		assertEquals("Keys: ac", text("#keys"))

		/** A handler written as a reference hands the event to its function. */
		click("#press")
		assertEquals("Pressed: click 0", text("#pressed"))

		eval("document.querySelector('#field').dispatchEvent(new CustomEvent('item-picked', { bubbles: true, detail: 'a' }))")
		frame()
		assertEquals("Picked: a", text("#picked"))
		click("#send")
		assertEquals("Picked: ab", text("#picked"))

		/** A tab that isn't in front moves the focus without sending the events. */
		send("Emulation.setFocusEmulationEnabled", buildJsonObject { put("enabled", true) })
		eval("document.querySelector('#field').focus()")
		frame()
		assertEquals("Focus inside: true", text("#inside"))
		assertEquals("Focused: INPUT", text("#focused"))
		eval("document.querySelector('#field').blur()")
		frame()
		assertEquals("Focus inside: false", text("#inside"))
		assertEquals("Focused: BODY", text("#focused"))
	}
}
