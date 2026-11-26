package io.github.ayfri.lithe

import kotlin.test.Test
import kotlin.test.assertEquals

class AttributesTest {
	@Test
	fun keepsTheStringOnlyWhenTheConditionHolds() {
		assertEquals("active", "active" on true)
		assertEquals("", "active" on false)
	}

	@Test
	fun joinsTheWordsOfAListWithSingleSpaces() {
		assertEquals("a b c d 2", spaced(" a\t b", null, "", "  ", "c\r\nd ", 2.0))
		assertEquals("", spaced(null, " "))
		/** A no-break space is part of a class name in HTML. */
		assertEquals("a b", spaced("a b"))
	}
}
