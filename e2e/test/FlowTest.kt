package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class FlowTest : ExampleTest("examples/features/flow") {
	private fun Page.items() = string("[...document.querySelectorAll('#list li[data-item]')].map(item => item.dataset.item).join()")

	/** True when every item still on screen is the node it was at the start, which is what `key` is for. */
	private fun Page.sameNodes() = string(
		"String([...document.querySelectorAll('#list li[data-item]')].every(item => !window.start[item.dataset.item] || window.start[item.dataset.item] === item))",
	)

	@Test
	fun branchesSwitchAndKeyedListsMoveTheirNodes() = page {
		val paragraph = "document.querySelector('p').textContent.replace(/\\s+/g, ' ')"
		assertEquals("before zero after", string(paragraph))
		click("#level")
		assertEquals("before one after", string(paragraph))
		click("#level")
		assertEquals("before two 2 after", string(paragraph).orEmpty().replace("two2", "two 2"))
		click("#level")
		assertEquals("before zero after", string(paragraph))

		eval("window.start = Object.fromEntries([...document.querySelectorAll('#list li[data-item]')].map(item => [item.dataset.item, item]))")
		click("#reverse")
		assertEquals("4,3,2,1", items())
		assertEquals("true", sameNodes())
		click("#rotate")
		assertEquals("3,2,1,4", items())
		click("#add")
		assertEquals("5,3,2,1,4", items())
		click("#remove")
		assertEquals("5,2,1,4", items())
		assertEquals("true", sameNodes())
		assertEquals(
			"head|item 5|-|item 2|-|item 1|-|item 4|-|tail",
			string("[...document.querySelector('#list').children].map(item => item.textContent).join('|')"),
		)
		assertEquals("odd5;1;", string("document.querySelector('#odd').textContent"))
		click("#clear")
		assertEquals("headtail", text("#list"))
		assertEquals("oddnone", text("#odd"))
		assertEquals("evennone", text("#even"))
		click("#add")
		assertEquals("6", items())
	}
}
