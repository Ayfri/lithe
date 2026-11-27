/** The reactivity benchmarks of Svelte (`benchmarking/benchmarks/reactivity`, adapted from js-reactivity-benchmark), written with the public API. */
package bench

import io.github.ayfri.lithe.derived
import io.github.ayfri.lithe.effect
import io.github.ayfri.lithe.state

/** One graph: each [step] writes sources, which the page applies in a microtask, and [check] tells whether the values match the last step. */
private class Graph(val iterations: Int, val step: (Int) -> Unit, val check: () -> Boolean)

/** What keeps the computations from being optimized away. */
private var sink = 0

private fun busy() {
	var a = 0
	for (i in 0..<100) a++
	sink += a
}

private fun deep(): Graph {
	val length = 50
	val head = state(0)
	var last = derived { head.value }
	repeat(length - 1) {
		val previous = last
		last = derived { previous.value + 1 }
	}
	val tail = last
	effect { sink += tail.value }
	return Graph(500, { head.value = it + 1 }) { tail.value == head.value + length - 1 }
}

private fun broad(): Graph {
	val head = state(0)
	var last = derived { head.value }
	for (i in 0..<50) {
		val current = derived { head.value + i }
		val next = derived { current.value + 1 }
		effect { sink += next.value }
		last = next
	}
	val tail = last
	return Graph(100, { head.value = it + 1 }) { tail.value == head.value + 50 }
}

private fun diamond(): Graph {
	val width = 5
	val head = state(0)
	val branches = List(width) { derived { head.value + 1 } }
	val sum = derived { branches.sumOf { it.value } }
	effect { sink += sum.value }
	return Graph(500, { head.value = it + 1 }) { sum.value == (head.value + 1) * width }
}

private fun triangle(): Graph {
	val width = 10
	val head = state(0)
	var current = derived { head.value }
	val list = ArrayList<() -> Int>()
	repeat(width) {
		val previous = current
		list.add { previous.value }
		current = derived { previous.value + 1 }
	}
	val sum = derived { list.sumOf { it() } }
	effect { sink += sum.value }
	return Graph(200, { head.value = it + 1 }) { sum.value == width * head.value + width * (width - 1) / 2 }
}

private fun mux(): Graph {
	val heads = List(100) { state(0) }
	val joined = derived { heads.map { it.value } }
	val split = List(heads.size) { index -> derived { joined.value[index] } }.map { source -> derived { source.value + 1 } }
	for (value in split) effect { sink += value.value }
	return Graph(heads.size, { heads[it].value++ }) { split.indices.all { split[it].value == heads[it].value + 1 } }
}

private fun repeated(): Graph {
	val size = 30
	val head = state(0)
	val current = derived {
		var result = 0
		for (i in 0..<size) result += head.value
		result
	}
	effect { sink += current.value }
	return Graph(500, { head.value = it + 1 }) { current.value == head.value * size }
}

private fun unstable(): Graph {
	val head = state(0)
	val double = derived { head.value * 2 }
	val inverse = derived { -head.value }
	val current = derived {
		var result = 0
		for (i in 0..<20) result += if (head.value % 2 != 0) double.value else inverse.value
		result
	}
	effect { sink += current.value }
	return Graph(500, { head.value = it + 1 }) { current.value == 20 * if (head.value % 2 != 0) head.value * 2 else -head.value }
}

private fun avoidable(): Graph {
	val head = state(0)
	val first = derived { head.value }
	val second = derived {
		first.value
		0
	}
	val third = derived {
		busy()
		second.value + 1
	}
	val fourth = derived { third.value + 2 }
	val fifth = derived { fourth.value + 3 }
	effect {
		sink += fifth.value
		busy()
	}
	return Graph(1000, { head.value = it + 1 }) { fifth.value == 6 }
}

/** Many effects on one source, of which each run reads it again: what a selection shared by the rows of a list does. */
private fun fanout(): Graph {
	val head = state(0)
	var runs = 0
	repeat(5000) { index ->
		effect { if (head.value == index) runs++ }
	}
	return Graph(10, { head.value = it + 1 }) { runs > 0 }
}

/** One computation over many sources, of which one changes at a time. */
private fun wide(): Graph {
	val sources = List(2000) { state(it) }
	val sum = derived { sources.sumOf { it.value } }
	effect { sink += sum.value }
	return Graph(20, { sources[it].value-- }) { sum.value == sources.sumOf { it.value } }
}

private val graphs = mapOf(
	"deep" to ::deep, "broad" to ::broad, "diamond" to ::diamond, "triangle" to ::triangle, "mux" to ::mux, "repeated" to ::repeated,
	"unstable" to ::unstable, "avoidable" to ::avoidable, "fanout" to ::fanout, "wide" to ::wide,
)

/** Builds the graph [name] in the calling scope, and gives it to the test page as `graph`. */
fun exposeGraph(name: String) {
	val graph = graphs.getValue(name)()
	val handle: dynamic = js("({})")
	handle.iterations = graph.iterations
	handle.step = graph.step
	handle.check = graph.check
	js("globalThis").graph = handle
}
