package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class BlocksTest : ExampleTest("examples/features/blocks") {
	private fun Page.texts(selector: String) = string("[...document.querySelectorAll('$selector')].map(node => node.textContent).join('|')")

	/** Remembers the node [selector] finds, for [isSame] to compare with the one it finds later. */
	private fun Page.keep(selector: String) = eval("window.kept = document.querySelector('$selector')")

	private fun Page.isSame(selector: String) = string("String(window.kept === document.querySelector('$selector'))")

	@Test
	fun aKeyBlockStartsOverWhenItsValueChanges() = page {
		click("#keyed")
		assertEquals("user ada: 1", text("#keyed"))
		keep("#keyed")
		click("#add")
		assertEquals("true", isSame("#keyed"))

		click("#user")
		assertEquals("user grace: 0", text("#keyed"))
		assertEquals("false", isSame("#keyed"))
		assertEquals("grace - blocks", string("document.title"))
	}

	@Test
	fun aVariableTagKeepsItsComponentUntilItHoldsAnotherOne() = page {
		click("#variable")
		keep("#variable")
		click("#rename")
		assertEquals("view!: 1", text("#variable"))
		click("#tab")
		assertEquals("view!: 1", text("#variable"))
		assertEquals("true", isSame("#variable"))

		click("#tab")
		assertEquals("view!|page a", texts(".note"))
		assertEquals(null, string("document.querySelector('#variable')?.textContent"))
		click("#tab")
		assertEquals("view!: 0", text("#variable"))

		click("#page")
		assertEquals("page b", texts(".note"))
		assertEquals("keyed|variable", string("[...document.querySelectorAll('button')].slice(-2).map(button => button.id).join('|')"))
	}

	@Test
	fun loopsSwitchToTheirElseAndLocalValuesFollowTheState() = page {
		assertEquals("1 doubled 2|2 doubled 4|3 doubled 6", texts("#list li"))
		assertEquals("small 6", text("#total"))
		keep("[data-item=\"2\"]")
		click("#add")
		assertEquals("1 doubled 2|2 doubled 4|3 doubled 6|4 doubled 8", texts("#list li"))
		assertEquals("true", isSame("[data-item=\"2\"]"))
		assertEquals("big 10", text("#total"))

		click("#clear")
		assertEquals("nothing for ada", texts("#list li"))
		assertEquals("no row", texts("tbody tr"))
		assertEquals("small 0", text("#total"))
		click("#user")
		assertEquals("nothing for grace", texts("#list li"))

		click("#add")
		assertEquals("1 doubled 2", texts("#list li"))
		assertEquals("0 n1", texts("tbody tr"))
	}
}
