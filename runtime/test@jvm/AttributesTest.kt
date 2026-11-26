package io.github.ayfri.lithe

import kotlin.test.Test
import kotlin.test.assertEquals

class AttributesTest {
	@Test
	fun keepsTheStringOnlyWhenTheConditionHolds() {
		assertEquals("active", "active" on true)
		assertEquals("", "active" on false)
	}
}
