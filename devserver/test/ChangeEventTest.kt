package io.github.ayfri.lithe.devserver

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class ChangeEventTest {
	@Test
	fun onlyStylesheetsGiveASortedCssEvent() {
		val event = changeEvent(setOf(Path.of("site/b.css"), Path.of("a.css"), Path.of("other/a.css")))
		assertEquals(SseEvent("css", "a.css\nb.css"), event)
	}

	@Test
	fun anyOtherFileGivesAReload() {
		assertEquals(SseEvent("reload", ""), changeEvent(setOf(Path.of("a.css"), Path.of("main.kt"))))
	}

	@Test
	fun directoryGivesAReload() {
		assertEquals("reload", changeEvent(setOf(Files.createTempDirectory("lithe-dir"))).name)
	}

	@Test
	fun extensionIsCaseInsensitive() {
		assertEquals(SseEvent("css", "STYLE.CSS"), changeEvent(setOf(Path.of("STYLE.CSS"))))
	}
}
