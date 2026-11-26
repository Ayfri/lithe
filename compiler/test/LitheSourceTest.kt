package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertEquals

class LitheSourceTest {
	@Test
	fun componentNameComesFromFileName() {
		assertEquals("Counter", LitheSource("src/components/Counter.lithe", "").componentName)
		assertEquals("Nav", LitheSource("src\\Nav.lithe", "").componentName)
	}

	@Test
	fun bomAndLineEndsAreNormalizedWithoutMovingLines() {
		val source = LitheSource("a.lithe", "${Char(0xFEFF)}one\r\ntwo\rthree")
		assertEquals("one\ntwo\nthree", source.content)
		assertEquals(Position(3, 1), source.position(source.content.indexOf("three")))
	}

	@Test
	fun columnsCountTabsAsOneAndLastLineNeedsNoNewline() {
		val source = LitheSource("a.lithe", "a\n\t\tx\nlast")
		assertEquals(Position(2, 3), source.position(source.content.indexOf('x')))
		assertEquals(Position(3, 5), source.position(source.content.length))
		assertEquals(Position(1, 1), source.position(0))
	}

	@Test
	fun packageAndIdComeFromSlashAndBackslashPaths() {
		assertEquals("ui.forms", LitheSource("src/ui/forms/Input.lithe", "").packageName)
		assertEquals("ui", LitheSource("src\\ui\\Counter.lithe", "").packageName)
		assertEquals("", LitheSource("src/Counter.lithe", "").packageName)
		assertEquals("src/ui/Counter.lithe", LitheSource("src\\ui\\Counter.lithe", "").id)
	}

	@Test
	fun independentErrorsComeOutInSourceOrder() {
		val source = LitheSource("src/Counter.lithe", "<div>\n<p>\n</span>\n")
		val diagnostics = Diagnostics(source)
		diagnostics.error(Span(10, 11), "later")
		diagnostics.error(Span(2, 3), "first")
		assertEquals(listOf("src/Counter.lithe:1:3: first", "src/Counter.lithe:3:1: later"), diagnostics.list.map { it.toString() })
	}
}
