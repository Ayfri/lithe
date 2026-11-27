package io.github.ayfri.lithe.e2e

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals

class StateTest : ExampleTest("examples/features/state") {
	private fun Page.attributes(selector: String) =
		string("[...document.querySelector(${quote(selector)}).attributes].map(a => a.name + '=' + a.value).sort().join(' ')")

	@Test
	fun stateDerivedValuesAndEventsUpdateThePage() = page {
		click("#add")
		click("#add")
		assertEquals("2 × 2 = 4", text("#add"))
		assertEquals("2 times", text("#label"))
		click("#ratio")
		assertEquals("ratio 0.30000000000000004", text("#ratio"))

		assertEquals("id=note", attributes("#note"))
		click("#write")
		assertEquals("Note: written at 2", text("#note"))
		assertEquals("data-note=written at 2 id=note title=written at 2", attributes("#note"))
		assertEquals("aria-pressed=true disabled= id=write type=button", attributes("#write"))
		click("#reset")
		assertEquals("Note: ", text("#note"))
		assertEquals("id=note", attributes("#note"))
		assertEquals("aria-pressed=false id=write type=button", attributes("#write"))

		type("#keys", "ab")
		send("Input.dispatchKeyEvent", buildJsonObject {
			put("type", "keyDown")
			put("key", "Enter")
		})
		frame()
		assertEquals("Enter in 2", text("#key"))
		click("#submit")
		click("#submit")
		assertEquals("Submit 2", text("#submit"))
		click("#inner")
		assertEquals("Note: #top", text("#note"))
		assertEquals("", string("location.hash"))
	}

	@Test
	fun aWriteToADerivedValueHoldsUntilItsSourceChanges() = page {
		assertEquals("run 0", string("document.querySelector('#name').value"))
		type("#name", "mine")
		assertEquals("mine", text("#named"))
		click("#add")
		assertEquals("run 1", text("#named"))
		assertEquals("run 1", string("document.querySelector('#name').value"))
	}
}
