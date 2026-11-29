package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class BindingsTest : ExampleTest("examples/features/bindings") {
	private fun Page.controls() = string(
		"['#name', '#bio', '#plain'].map(s => document.querySelector(s).value).concat(['#accept', '#mirror'].map(s => document.querySelector(s).checked)).join('|')",
	)

	@Test
	fun boundControlsAndStateStayInSync() = page {
		assertEquals("Ada|First line|start|true|true", controls())
		/** The range is bound after `min`, `max` and `step`, so its value is not clamped to the defaults. */
		assertEquals("30", string("document.querySelector('#volume').value"))

		type("#name", "Linus")
		type("#bio", "Second\nline")
		click("#accept")
		assertEquals("Linus | Second\nline | false | 30", text("#summary"))
		assertEquals("false", string("String(document.querySelector('#mirror').checked)"))

		/** Controls the user touched still follow the state: their properties are written, not only their attributes. */
		type("#plain", "typed")
		click("#mirror")
		click("#reset")
		/** `accepted` did not change, so the user's click on the mirror stays, until the state changes again. */
		assertEquals("Grace|Second\nline|reset|false|true", controls())
		click("#accept")
		click("#accept")
		assertEquals("Grace|Second\nline|reset|false|false", controls())

		/** Picking an option, like a user does, makes its `selected` attribute stop counting. */
		eval("(() => { const select = document.querySelector('#size'); select.value = 'm'; select.value = 'l' })()")
		click("#medium")
		assertEquals("m", string("document.querySelector('#size').value"))

		click("#star")
		assertEquals("Rating 3", text("#rating"))
		assertEquals("3 stars", text("#star"))
		click("#max")
		assertEquals("5 stars", text("#star"))
	}

	@Test
	fun aRangeOrColorInputTheBrowserCreatesShowsTheState() = page {
		click("#more")
		assertEquals("30|#336699", string("['#late-volume', '#tint'].map(s => document.querySelector(s).value).join('|')"))
		assertEquals("Ada | First line | true | 30", text("#summary"))
	}
}
