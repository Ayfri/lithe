package io.github.ayfri.lithe.intellij

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The Marketplace wants an SVG of 40 by 40 with a margin, and a variant for dark themes, in `META-INF` of the plugin. */
class PluginIconTest {
	private fun icon(name: String) = checkNotNull(PluginIconTest::class.java.classLoader.getResourceAsStream("META-INF/$name")) { "no $name" }.readAllBytes().decodeToString()

	@Test
	fun bothIconsAre40By40WithAMarginAroundTheMark() {
		for (name in listOf("pluginIcon.svg", "pluginIcon_dark.svg")) {
			val svg = icon(name)
			assertTrue("width=\"40\" height=\"40\"" in svg, name)
			/** The mark is at least 2 pixels from every edge: a box of 72 units drawn at 40 pixels, the mark 2 units from its box edge plus the margin. */
			val box = Regex("viewBox=\"(-?\\d+) (-?\\d+) (\\d+) (\\d+)\"").find(svg)!!.groupValues.drop(1).map(String::toInt)
			assertEquals(listOf(-4, -4, 72, 72), box, name)
			assertNotNull(Regex("<svg ").find(svg))
		}
	}

	@Test
	fun theDarkIconIsAnotherFile() {
		assertTrue(icon("pluginIcon.svg") != icon("pluginIcon_dark.svg"))
	}
}
