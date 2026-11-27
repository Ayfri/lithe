package io.github.ayfri.lithe.e2e

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals

class EventsTest : ExampleTest("examples/features/events") {
	@Test
	fun customAndPropertylessEventsRunTheirHandlers() = page {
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
