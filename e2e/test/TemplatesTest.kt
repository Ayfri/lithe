package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class TemplatesTest : ExampleTest("examples/features/templates") {
	private fun Page.texts(selector: String) = string("[...document.querySelectorAll('$selector')].map(node => node.textContent).join('|')")

	private fun Page.branches() = listOf("#when", "#if", "#area").map { text(it) }

	@Test
	fun whenAndValConditionsPickABranchAndFollowTheirValue() = page {
		assertEquals(listOf("none", "no shape", "nothing"), branches())
		assertEquals("pair", text("#count"))
		assertEquals("", texts("#large"))

		click("#shape")
		assertEquals(listOf("circle 1", "radius 1", "small"), branches())
		click("#size")
		assertEquals(listOf("circle 2", "radius 2", "over three: 12"), branches())
		click("#size")
		assertEquals(listOf("big circle 3", "radius 3", "over three: 27"), branches())
		assertEquals("large", texts("#large"))

		click("#shape")
		assertEquals(listOf("area 9", "side 3", "over three: 9"), branches())
		click("#shape")
		assertEquals(listOf("none", "no shape", "nothing"), branches())

		click("#add")
		assertEquals("3 names", text("#count"))
	}

	@Test
	fun localMarkupRendersFromCallsTagsAndProps() = page {
		assertEquals("#Ada|#Grace|#size 1|#typed", texts("#chips span"))
		assertEquals("chip info|chip info|chip ok|chip tag", string("[...document.querySelectorAll('#chips span')].map(node => node.className).join('|')"))
		assertEquals("1|0", texts("#countdown i"))
		assertEquals("ADA|GRACE", texts("#referenced td"))
		assertEquals("Names (2)", texts("#filled th"))
		assertEquals("Ada 1|Grace 1", texts("#filled td"))

		click("#size")
		click("#add")
		assertEquals("#Ada|#Grace|#n2|#size 2|#typed", texts("#chips span"))
		assertEquals("2|1|0", texts("#countdown i"))
		assertEquals("ADA|GRACE|N2", texts("#referenced td"))
		assertEquals("Names (3)", texts("#filled th"))
		assertEquals("Ada 2|Grace 2|n2 2", texts("#filled td"))
	}

	@Test
	fun anEffectFollowsWhatItReadsOutsideOfUntracked() = page {
		assertEquals("0", text("#runs"))
		type("#value", "new")
		assertEquals("1", text("#runs"))
		/** The size is only read in `untracked`, so changing it doesn't run the effect. */
		click("#size")
		assertEquals("1", text("#runs"))
		type("#value", "newer")
		assertEquals("3", text("#runs"))
		type("#value", "new")
		type("#echo", "hi")
		assertEquals("5", text("#runs"))
		assertEquals("new HI", text("#typed"))
		assertEquals("#new", texts("#chips span:last-child"))
	}
}
