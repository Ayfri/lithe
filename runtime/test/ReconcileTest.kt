package io.github.ayfri.lithe

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class ReconcileTest {
	private fun staying(vararg positions: Int) = stayingItems(positions).let { kept -> positions.filterIndexed { index, _ -> kept[index] == 1 } }

	@Test
	fun aSwapMovesTwoItems() = assertEquals(listOf(1, 2, 3), staying(4, 1, 2, 3, 0))

	@Test
	fun anItemMovedToTheFrontIsTheOnlyOneThatMoves() = assertEquals(listOf(0, 1, 2), staying(3, 0, 1, 2))

	@Test
	fun newItemsNeverStay() = assertEquals(listOf(0, 1), staying(-1, 0, -1, 1, -1))

	@Test
	fun nothingToKeep() {
		assertEquals(emptyList(), staying())
		assertEquals(emptyList(), staying(-1, -1))
	}

	@Test
	fun randomListsKeepALongestIncreasingSubsequence() {
		val random = Random(20261126)
		repeat(2000) {
			val positions = (0..<random.nextInt(60)).shuffled(random).map { if (random.nextInt(5) == 0) -1 else it }.toIntArray()
			val kept = staying(*positions)
			assertEquals(kept.sorted(), kept, "${positions.toList()}")
			/** The length of the longest one, by the quadratic definition. */
			val lengths = IntArray(positions.size)
			for (index in positions.indices) {
				if (positions[index] < 0) continue
				lengths[index] = 1 + ((0..<index).filter { positions[it] in 0..<positions[index] }.maxOfOrNull { lengths[it] } ?: 0)
			}
			assertEquals(lengths.maxOrNull() ?: 0, kept.size, "${positions.toList()}")
		}
	}
}
