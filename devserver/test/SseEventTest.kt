package io.github.ayfri.lithe.devserver

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SseEventTest {
	@Test
	fun everyLineBreakKindBecomesADataLine() {
		val frame = SseEvent("build-error", "a\r\nb\rc").frame()
		assertEquals("event: build-error\ndata: a\ndata: b\ndata: c\n\n", frame)
		assertFalse('\r' in frame)
	}

	@Test
	fun emptyDataIsOneEmptyDataLine() {
		assertEquals("event: reload\ndata: \n\n", SseEvent("reload", "").frame())
	}
}
