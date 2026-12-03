/**
 * The reactivity graphs of `benchmarks/table` (`src@js/bench/graphs.kt`) with the Compose runtime: `mutableIntStateOf` where Lithe has a state,
 * `derivedStateOf` where it has a `derived`, and a composable that reads the value where it has an `effect`. Compose has no effect outside a composition,
 * a composable is how a Compose page follows state, and only the composables whose values changed compose again.
 */
package bench.compose

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import kotlinx.coroutines.promise
import kotlin.coroutines.CoroutineContext

/** One graph: each [step] writes sources, and [check] tells whether the values match the last step. The [effects] are composed once. */
private class Graph(val iterations: Int, val effects: List<() -> Unit>, val step: (Int) -> Unit, val check: () -> Boolean)

/** What keeps the computations from being optimized away. */
private var sink = 0

private fun busy() {
	var a = 0
	for (i in 0..<100) a++
	sink += a
}

private fun deep(): Graph {
	val length = 50
	val head = mutableIntStateOf(0)
	var last: State<Int> = derivedStateOf { head.intValue }
	repeat(length - 1) {
		val previous = last
		last = derivedStateOf { previous.value + 1 }
	}
	val tail = last
	return Graph(500, listOf { sink += tail.value }, { head.intValue = it + 1 }) { tail.value == head.intValue + length - 1 }
}

private fun broad(): Graph {
	val head = mutableIntStateOf(0)
	var last: State<Int> = derivedStateOf { head.intValue }
	val effects = ArrayList<() -> Unit>()
	for (i in 0..<50) {
		val current = derivedStateOf { head.intValue + i }
		val next = derivedStateOf { current.value + 1 }
		effects.add { sink += next.value }
		last = next
	}
	val tail = last
	return Graph(100, effects, { head.intValue = it + 1 }) { tail.value == head.intValue + 50 }
}

private fun diamond(): Graph {
	val width = 5
	val head = mutableIntStateOf(0)
	val branches = List(width) { derivedStateOf { head.intValue + 1 } }
	val sum = derivedStateOf { branches.sumOf { it.value } }
	return Graph(500, listOf { sink += sum.value }, { head.intValue = it + 1 }) { sum.value == (head.intValue + 1) * width }
}

private fun triangle(): Graph {
	val width = 10
	val head = mutableIntStateOf(0)
	var current: State<Int> = derivedStateOf { head.intValue }
	val list = ArrayList<() -> Int>()
	repeat(width) {
		val previous = current
		list.add { previous.value }
		current = derivedStateOf { previous.value + 1 }
	}
	val sum = derivedStateOf { list.sumOf { it() } }
	return Graph(200, listOf { sink += sum.value }, { head.intValue = it + 1 }) { sum.value == width * head.intValue + width * (width - 1) / 2 }
}

private fun mux(): Graph {
	val heads = List(100) { mutableIntStateOf(0) }
	val joined = derivedStateOf { heads.map { it.intValue } }
	val split = List(heads.size) { index -> derivedStateOf { joined.value[index] } }.map { source -> derivedStateOf { source.value + 1 } }
	return Graph(heads.size, split.map { value -> { sink += value.value } }, { heads[it].intValue++ }) {
		split.indices.all { split[it].value == heads[it].intValue + 1 }
	}
}

private fun repeated(): Graph {
	val size = 30
	val head = mutableIntStateOf(0)
	val current = derivedStateOf {
		var result = 0
		for (i in 0..<size) result += head.intValue
		result
	}
	return Graph(500, listOf { sink += current.value }, { head.intValue = it + 1 }) { current.value == head.intValue * size }
}

private fun unstable(): Graph {
	val head = mutableIntStateOf(0)
	val double = derivedStateOf { head.intValue * 2 }
	val inverse = derivedStateOf { -head.intValue }
	val current = derivedStateOf {
		var result = 0
		for (i in 0..<20) result += if (head.intValue % 2 != 0) double.value else inverse.value
		result
	}
	return Graph(500, listOf { sink += current.value }, { head.intValue = it + 1 }) {
		current.value == 20 * if (head.intValue % 2 != 0) head.intValue * 2 else -head.intValue
	}
}

private fun avoidable(): Graph {
	val head = mutableIntStateOf(0)
	val first = derivedStateOf { head.intValue }
	val second = derivedStateOf {
		first.value
		0
	}
	val third = derivedStateOf {
		busy()
		second.value + 1
	}
	val fourth = derivedStateOf { third.value + 2 }
	val fifth = derivedStateOf { fourth.value + 3 }
	val effect = {
		sink += fifth.value
		busy()
	}
	return Graph(1000, listOf(effect), { head.intValue = it + 1 }) { fifth.value == 6 }
}

/** Many effects on one source, of which each run reads it again: what a selection shared by the rows of a list does. */
private fun fanout(): Graph {
	val head = mutableIntStateOf(0)
	var runs = 0
	return Graph(10, List(5000) { index -> { if (head.intValue == index) runs++ } }, { head.intValue = it + 1 }) { runs > 0 }
}

/** One computation over many sources, of which one changes at a time. */
private fun wide(): Graph {
	val sources = List(2000) { mutableIntStateOf(it) }
	val sum = derivedStateOf { sources.sumOf { it.intValue } }
	return Graph(20, listOf { sink += sum.value }, { sources[it].intValue-- }) { sum.value == sources.sumOf { it.intValue } }
}

private val graphs = mapOf(
	"deep" to ::deep, "broad" to ::broad, "diamond" to ::diamond, "triangle" to ::triangle, "mux" to ::mux, "repeated" to ::repeated,
	"unstable" to ::unstable, "avoidable" to ::avoidable, "fanout" to ::fanout, "wide" to ::wide,
)

/** Composes again when what [block] reads changes, like an effect. */
@Composable
private fun Effect(block: () -> Unit) {
	block()
}

/** The graphs compose no node. */
private class NoNodes : AbstractApplier<Unit>(Unit) {
	override fun insertTopDown(index: Int, instance: Unit) {}
	override fun insertBottomUp(index: Int, instance: Unit) {}
	override fun remove(index: Int, count: Int) {}
	override fun move(from: Int, to: Int, count: Int) {}
	override fun onClear() {}
}

/** Runs a block in a microtask, like the dispatcher `renderComposable` gives its recomposer. */
private object Microtasks : CoroutineDispatcher() {
	override fun dispatch(context: CoroutineContext, block: Runnable) {
		js("queueMicrotask")({ block.run() })
	}
}

/**
 * Builds the graph [name], composes its effects, and gives it to the test page as `graph`. Its `step` hands the writes to the recomposer at once, which
 * Compose HTML does in a microtask, and gives a promise of the moment the recomposer is idle again, once the effects that read a changed value ran.
 */
fun exposeGraph(name: String) {
	val graph = graphs.getValue(name)()
	val context = clock + Microtasks
	val recomposer = Recomposer(context)
	val scope = CoroutineScope(context)
	scope.launch(start = CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
	Composition(NoNodes(), recomposer).setContent {
		for (effect in graph.effects) Effect(effect)
	}
	val handle: dynamic = js("({})")
	handle.iterations = graph.iterations
	handle.step = { step: Int ->
		graph.step(step)
		Snapshot.sendApplyNotifications()
		scope.promise(start = CoroutineStart.UNDISPATCHED) { recomposer.awaitIdle() }
	}
	handle.check = graph.check
	js("globalThis").graph = handle
}
