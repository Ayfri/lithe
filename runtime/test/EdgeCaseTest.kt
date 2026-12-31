package io.github.ayfri.lithe

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue

/** Orders of runs, disposals and writes that a page rarely makes, which the reactivity still has to get right. */
class EdgeCaseTest {
	private val scope = Scope()
	private val log = ArrayList<String>()

	private fun effect(block: () -> Unit) = scope.run { Effect(block) }

	@Test
	fun anEffectDisposedByAnEarlierOneOfTheSamePassNeverRunsAgain() {
		var count by state(0)
		val child = Scope()
		effect { if (count == 1) child.dispose() }
		child.run { Effect { log += "child $count" } }
		count = 1
		flush()
		assertEquals(listOf("child 0"), log)
	}

	@Test
	fun aCleanupThatWritesAStateRunsItsReadersInTheSamePass() {
		var removed by state(0)
		var shown by state(true)
		effect { log += "removed $removed" }
		effect { if (shown) onDispose { removed++ } }
		shown = false
		flush()
		assertEquals(listOf("removed 0", "removed 1"), log)
	}

	@Test
	fun anEffectThatWritesWhatItReadsUntrackedStillRunsUntilItSettles() {
		var count by state(0)
		effect {
			log += "$count"
			if (count < 3) untracked { count++ }
		}
		flush()
		assertEquals(listOf("0", "1", "2", "3"), log)
	}

	@Test
	fun aBlockWhoseScopeLeftBeforeThePassNeverRuns() {
		val gone = Scope()
		gone.run {
			afterRender {
				log += "mounted"
				onDispose { log += "cleaned" }
			}
		}
		gone.dispose()
		flush()
		assertEquals(emptyList(), log)
	}

	@Test
	fun aBlockOfARunThatARerunReplacedNeverRuns() {
		var n by state(0)
		effect {
			val seen = n
			afterRender {
				log += "mount $seen"
				onDispose { log += "unmount $seen" }
			}
		}
		n = 1
		flush()
		n = 2
		flush()
		assertEquals(listOf("mount 1", "unmount 1", "mount 2"), log)
	}

	@Test
	fun anEffectCreatedByACleanupDoesNotOutliveIt() {
		var count by state(0)
		effect {
			onDispose { Effect { log += "late $count" } }
		}
		scope.dispose()
		log.clear()
		count = 1
		flush()
		assertEquals(emptyList(), log, "an effect a cleanup creates has no owner left to dispose it")
	}

	@Test
	fun aDerivedValueThatWritesAStateDuringItsComputationSettles() {
		var count by state(1)
		var mirrored by state(0)
		val doubled by derived {
			mirrored = count
			count * 2
		}
		effect { log += "$doubled $mirrored" }
		count = 2
		flush()
		assertEquals("4 2", log.last())
	}

	@Test
	fun aDerivedValueThatReadsItselfFailsInsteadOfLooping() {
		lateinit var self: Derived<Int>
		self = derived { self.value + 1 }
		assertFails { self.value }
	}

	@Test
	fun aSelectorWhoseKeyChangesTwiceBeforeThePassRunsTheReadersOfTheFirstAndLastKeysOnly() {
		var selected by state(1)
		val isSelected = scope.run { keySelector { selected } }
		for (key in 1..3) scope.run { Effect { log += "$key:${isSelected(key)}" } }
		log.clear()
		selected = 2
		selected = 3
		flush()
		assertEquals(listOf("1:false", "3:true"), log)
	}

	@Test
	fun aFailingCleanupLetsTheRerunHappen() {
		var count by state(0)
		effect {
			val seen = count
			onDispose { if (seen == 0) error("cleanup") }
			log += "run $seen"
		}
		count = 1
		assertEquals("cleanup", assertFails { flush() }.message)
		assertEquals(listOf("run 0", "run 1"), log)
	}

	/** What a `@try` around a component sets: an `effect` that fails while the page updates goes to it, a `mount` block that fails doesn't. */
	@Test
	fun aFailingEffectGoesToTheTryAroundItAndAFailingMountBlockDoesNot() {
		val boundary = Scope().apply { onError = { log += "caught ${it.message}" } }
		var count by state(0)
		boundary.run {
			Effect(deferred = true) { if (count == 1) error("effect") }
			afterRender { error("mount") }
		}
		assertEquals("mount", assertFails { flush() }.message)
		count = 1
		flush()
		assertEquals(listOf("caught effect"), log)
	}

	/** A `@for` gives a row its new item while the page updates, which an `@if` of the row follows: what the `@if` shows must not see that item first. */
	@Test
	fun aBlockEmptiedDuringThePassGoesBeforeTheEffectsInsideItRun() {
		var name by state<String?>("a")
		val item = state<String?>(null)
		var count by state(0)
		effect { item.value = name }
		effect { if (item.value != null) Effect { log += "$count ${item.value!!}" } }
		count = 1
		name = null
		flush()
		count = 2
		name = "b"
		flush()
		assertEquals(listOf("0 a", "2 b"), log)
	}

	@Test
	fun aBlockEmptiedByAnEffectOrAMountBlockGoesBeforeTheNextOnesInsideItRun() {
		var name by state<String?>("a")
		var count by state(0)
		scope.run { Effect(deferred = true) { if (count == 1) name = null } }
		effect {
			if (name != null) {
				Effect(deferred = true) { log += "$count ${name!!}" }
				afterRender { log += "mount ${name!!}" }
			}
		}
		flush()
		count = 1
		flush()
		scope.run { afterRender { name = null } }
		name = "b"
		flush()
		assertEquals(listOf("0 a", "mount a"), log)
	}

	/** `@key(version)` around a component whose `effect` writes `version`, next to a `mount` block, which brings the `@key` up to date before it runs. */
	@Test
	fun aBlockItsOwnContentKeepsRebuildingFailsInsteadOfLooping() {
		var version by state(0)
		effect {
			version
			Effect(deferred = true) { untracked { if (version < 10_000) version++ } }
			afterRender {}
		}
		assertEquals("An effect keeps changing the state it reads.", assertFails { flush() }.message)
		assertTrue(version < 2000, "stopped after $version")
	}

	@Test
	fun anEffectAroundAnotherOneRunsOnceForAChangeOfBoth() {
		var source by state(0)
		val copy = state(0)
		var other by state(0)
		effect { copy.value = source }
		scope.run {
			Effect(deferred = true) {
				log += "outer ${copy.value}"
				Effect { log += "inner $other" }
			}
		}
		flush()
		log.clear()
		source = 1
		other = 1
		flush()
		assertEquals(1, log.count { it == "outer 1" }, "$log")
	}

	@Test
	fun manyEffectsCreatedInReverseOrderOfTheirWritesRunInCreationOrder() {
		val states = List(5) { state(0) }
		for (index in states.indices) effect { log += "$index:${states[index].value}" }
		log.clear()
		for (index in states.indices.reversed()) states[index].value = 1
		flush()
		assertEquals(List(5) { "$it:1" }, log)
	}
}
