package io.github.ayfri.lithe

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ComposeNode
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.currentComposer
import androidx.compose.runtime.key
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals

/** Pins the Compose behavior the DOM applier relies on to adopt nodes in composition order. */
class CompositionOrderTest {
	private class Named(val name: String)

	private class RecordingApplier(val log: MutableList<String>) : AbstractApplier<Named>(Named("root")) {
		override fun down(node: Named) {
			log += "down ${node.name}"
			super.down(node)
		}

		override fun up() {
			log += "up ${current.name}"
			super.up()
		}

		override fun insertTopDown(index: Int, instance: Named) {
			log += "insertTopDown ${instance.name} at $index"
		}

		override fun insertBottomUp(index: Int, instance: Named) {
			log += "insertBottomUp ${instance.name} at $index"
		}

		override fun remove(index: Int, count: Int) {}

		override fun move(from: Int, to: Int, count: Int) {}

		override fun onClear() {}
	}

	@Composable
	private fun Node(name: String, content: @Composable () -> Unit = {}) {
		val applier = currentComposer.applier as RecordingApplier
		ComposeNode<Named, RecordingApplier>({
			applier.log += "factory $name in ${applier.current.name}"
			Named(name)
		}, {}, content)
	}

	@Composable
	private fun Wrapper(content: @Composable () -> Unit) {
		key(1) { content() }
	}

	@Test
	fun runsFactoriesInPreOrderWithTheParentCurrentAndClosesChildrenBeforeTheirParent() {
		val log = mutableListOf<String>()
		val recomposer = Recomposer(Dispatchers.Unconfined)
		val composition = Composition(RecordingApplier(log), recomposer)
		composition.setContent {
			Node("A") {
				Node("B") { Wrapper { Node("C") } }
				Node("D")
			}
		}
		composition.dispose()
		recomposer.cancel()

		val expected = listOf(
			"factory A in root", "insertTopDown A at 0", "down A",
			"factory B in A", "insertTopDown B at 0", "down B",
			"factory C in B", "insertTopDown C at 0", "down C",
			"up C", "insertBottomUp C at 0",
			"up B", "insertBottomUp B at 0",
			"factory D in A", "insertTopDown D at 1", "down D",
			"up D", "insertBottomUp D at 1",
			"up A", "insertBottomUp A at 0",
		)
		assertEquals(expected, log)
	}
}
