package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertEquals

class LitheSourceTest {
	@Test
	fun componentNameComesFromFileName() {
		assertEquals("Counter", LitheSource("src/components/Counter.lithe", "").componentName)
		assertEquals("Nav", LitheSource("src\\Nav.lithe", "").componentName)
	}
}
