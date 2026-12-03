package io.github.ayfri.lithe

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

internal fun Signal<*>.observerCount() = generateSequence(firstObserver) { it.nextObserver }.count()

internal fun Reaction.sourceCount() = generateSequence(firstSource) { it.nextSource }.count()

/** The subscriptions of the reactive graph, cases from the signal tests of Svelte, and random graphs compared with a computation from scratch. */
class GraphTest {
	private val scope = Scope()
	private val log = ArrayList<String>()

	private fun effect(block: () -> Unit) = scope.run { Effect(block) }

	@Test
	fun readingASourceSeveralTimesNotifiesItsReaderOnce() {
		val first = state(1)
		val second = state(10)
		effect { log += "${first.value + second.value + first.value + second.value + first.value}" }
		repeat(3) {
			first.value++
			flush()
		}
		assertEquals(listOf("23", "26", "29", "32"), log)
		scope.dispose()
		assertEquals(0, first.observerCount())
		assertEquals(0, second.observerCount())
	}

	@Test
	fun aReaderThatReadsItsSourcesInAnotherOrderFollowsAllOfThem() {
		val reversed = state(false)
		val sources = List(4) { state(it) }
		effect { log += (if (reversed.value) sources.asReversed() else sources).joinToString("") { "${it.value}" } }
		reversed.value = true
		flush()
		for ((index, source) in sources.withIndex()) {
			source.value = index + 4
			flush()
		}
		assertEquals(listOf("0123", "3210", "3214", "3254", "3654", "7654"), log)
		scope.dispose()
		for (source in sources) assertEquals(0, source.observerCount())
	}

	@Test
	fun aSourceThatIsNoLongerReadLosesTheSubscription() {
		val count = state(3)
		val sources = List(3) { state(1) }
		effect { log += "${sources.take(count.value).sumOf { it.value }}" }
		count.value = 1
		flush()
		assertEquals(listOf(1, 0, 0), sources.map { it.observerCount() })
		sources[2].value = 5
		flush()
		count.value = 3
		flush()
		assertEquals(listOf("3", "1", "7"), log)
	}

	/** An event handler of a component that left, or a callback that runs late, can still read one of its derived values. */
	@Test
	fun aDerivedValueReadAfterItsScopeLeftDoesNotSubscribeForGood() {
		val source = state(1)
		val creator = Scope()
		val doubled = creator.run { derived { source.value * 2 } }
		assertEquals(2, doubled.value)
		creator.dispose()
		source.value = 4
		assertEquals(8, doubled.value)
		assertEquals(0, source.observerCount())
	}

	@Test
	fun anEffectThatDisposesItselfLeavesNoSubscription() {
		val stop = state(false)
		val source = state(1)
		effect {
			if (stop.value) scope.dispose()
			log += "${source.value}"
		}
		stop.value = true
		flush()
		source.value = 2
		flush()
		assertEquals(0, source.observerCount())
		assertEquals(0, stop.observerCount())
		assertEquals(listOf("1", "1"), log)
	}

	@Test
	fun whatADisposedScopeCreatesIsDisposedAtOnce() {
		val source = state(1)
		effect {
			scope.dispose()
			Effect { log += "child ${source.value}" }
		}
		source.value = 2
		flush()
		assertEquals(emptyList(), log)
		assertEquals(0, source.observerCount())
	}

	@Test
	fun anEffectThatWritesAValueBeforeItReadsItRunsOnce() {
		val trigger = state(0)
		val written = state(0)
		effect {
			written.value = trigger.value * 10
			log += "${written.value}"
		}
		trigger.value = 1
		flush()
		assertEquals(listOf("0", "10"), log)
	}

	@Test
	fun nestedEffectsFollowTheStateOfTheOuterOnes() {
		val outer = state(0)
		val inner = state(0)
		effect {
			val current = outer.value
			Effect { log += "$current ${inner.value + outer.value}" }
		}
		inner.value = 1
		flush()
		outer.value = 5
		flush()
		assertEquals(listOf("0 0", "0 1", "5 6"), log)
	}

	@Test
	fun aDerivedValueThatThrowsOnItsFirstRunRunsAgainWhenItsSourcesChange() {
		val broken = state(true)
		val value by derived { if (broken.value) error("broken") else "fine" }
		effect { log += runCatching { value }.getOrElse { it.message.orEmpty() } }
		broken.value = false
		flush()
		assertEquals(listOf("broken", "fine"), log)
	}

	@Test
	fun aDerivedValueLosesAndRegainsItsReaders() {
		val show = state(true)
		val source = state(1)
		val creator = Scope()
		val doubled = creator.run { derived { source.value * 2 } }
		creator.dispose()
		effect { log += if (show.value) "${doubled.value}" else "hidden" }
		show.value = false
		flush()
		assertEquals(0, source.observerCount())
		source.value = 3
		show.value = true
		flush()
		source.value = 4
		flush()
		assertEquals(listOf("2", "hidden", "6", "8"), log)
	}

	/**
	 * Layers of derived values, whose sources depend on a switch so that subscriptions change all the time, read by effects. After each batch of writes,
	 * every effect holds what a computation from scratch gives, and ran at most once.
	 */
	@Test
	fun randomGraphsMatchAComputationFromScratch() {
		repeat(200) { seed ->
			val random = Random(seed)
			val states = List(random.nextInt(2, 8)) { state(random.nextInt(5)) }
			val values = ArrayList<() -> Int>(states.map { source -> { source.value } })
			/** The same graph computed without the reactive runtime. */
			val naive = ArrayList<() -> Int>(states.indices.map { index -> { untracked { states[index].value } } })
			val graph = Scope()
			graph.run {
				repeat(random.nextInt(1, 25)) {
					val switch = random.nextInt(values.size)
					val even = List(random.nextInt(1, 4)) { random.nextInt(values.size) }
					val odd = List(random.nextInt(1, 4)) { random.nextInt(values.size) }
					val modulo = random.nextInt(2, 7)
					fun compute(read: List<() -> Int>): Int {
						val branch = if (read[switch]() % 2 == 0) even else odd
						return branch.fold(1) { total, index -> total * 31 + read[index]() } % modulo
					}
					val sources = values.toList()
					val expected = naive.toList()
					val value = derived { compute(sources) }
					values += { value.value }
					naive += { compute(expected) }
				}
			}
			val seen = HashMap<Int, Int>()
			val runs = HashMap<Int, Int>()
			val watched = List(random.nextInt(1, 10)) { random.nextInt(values.size) }
			graph.run {
				for ((effect, index) in watched.withIndex()) Effect {
					seen[effect] = values[index]()
					runs[effect] = (runs[effect] ?: 0) + 1
				}
			}
			repeat(40) { step ->
				runs.clear()
				repeat(random.nextInt(1, 4)) { states[random.nextInt(states.size)].value = random.nextInt(5) }
				/** A read between the writes and the flush brings part of the graph up to date early. */
				if (random.nextInt(3) == 0) {
					val _ = values[random.nextInt(values.size)]()
				}
				flush()
				for ((effect, index) in watched.withIndex()) {
					assertEquals(naive[index](), seen[effect], "seed $seed step $step effect $effect")
					check((runs[effect] ?: 0) <= 1) { "seed $seed step $step: effect $effect ran ${runs[effect]} times" }
				}
			}
			graph.dispose()
			for (source in states) assertEquals(0, source.observerCount(), "seed $seed leaves a subscription")
		}
	}
}
