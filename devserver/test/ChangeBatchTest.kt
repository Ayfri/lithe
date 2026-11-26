package io.github.ayfri.lithe.devserver

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChangeBatchTest {
	private val ms = 1_000_000L
	private val a = Path.of("a.css")
	private val b = Path.of("b.css")

	@Test
	fun drainsOnlyAfterTheLastAddWentQuiet() {
		val batch = ChangeBatch(50 * ms)
		batch.add(a, 0)
		batch.add(b, 40 * ms)
		assertNull(batch.drainIfQuiet(60 * ms))
		assertEquals(30 * ms, batch.remainingNanos(60 * ms))
		assertEquals(setOf(a, b), batch.drainIfQuiet(90 * ms))
	}

	@Test
	fun samePathComesOutOnce() {
		val batch = ChangeBatch(50 * ms)
		batch.add(a, 0)
		batch.add(a, 10 * ms)
		assertEquals(setOf(a), batch.drainIfQuiet(100 * ms))
	}

	@Test
	fun drainEmptiesTheBatch() {
		val batch = ChangeBatch(50 * ms)
		batch.add(a, 0)
		batch.drainIfQuiet(100 * ms)
		assertNull(batch.drainIfQuiet(200 * ms))
		assertNull(batch.remainingNanos(200 * ms))
	}
}
