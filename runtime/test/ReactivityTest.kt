package io.github.ayfri.lithe

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ReactivityTest {
	private val scope = Scope()
	private val log = ArrayList<String>()

	private fun effect(block: () -> Unit) = scope.run { Effect(block) }

	@Test
	fun anEffectRunsOncePerFlushForSeveralWrites() {
		var first by state("a")
		var second by state("b")
		effect { log += first + second }
		first = "c"
		second = "d"
		flush()
		assertEquals(listOf("ab", "cd"), log)
	}

	/** A top-level `derived` of a `.kt` file is created by whatever reads it first, which may leave the page while others still read it. */
	@Test
	fun aSelectorOnlyRunsTheReadersOfTheOldAndTheNewKey() {
		var selected by state(1)
		val isSelected = scope.run { keySelector { selected } }
		val rows = Scope()
		for (key in 1..3) rows.run { Effect { log += "$key:${isSelected(key)}" } }
		/** A second reader of a key, which leaves before it changes. */
		val gone = Scope()
		gone.run { Effect { log += "gone:${isSelected(2)}" } }
		gone.dispose()
		log.clear()
		selected = 2
		flush()
		assertEquals(listOf("1:false", "2:true"), log)
		rows.dispose()
		log.clear()
		effect { log += "again:${isSelected(2)} ${isSelected(1)}" }
		selected = 3
		flush()
		assertEquals(listOf("again:true false", "again:false false"), log)
		assertEquals(true, isSelected(3), "a read nothing follows")
	}

	@Test
	fun aDerivedValueOutlivesTheScopeThatCreatedItWhileSomethingReadsIt() {
		var count by state(1)
		val creator = Scope()
		val shared = creator.run { derived { count * 2 } }
		effect { log += "${shared.value}" }
		creator.dispose()
		count = 2
		flush()
		assertEquals(listOf("2", "4"), log)
		scope.dispose()
		assertEquals(0, shared.computation.sourceCount(), "nothing reads it anymore, so it lets go of its sources")
	}

	@Test
	fun aWriteToADerivedValueHoldsUntilASourceChanges() {
		var items by state(listOf("a", "b"))
		var selected by derived { items.first() }
		effect { log += selected }
		selected = "b"
		flush()
		/** Other items, even with the same first one. */
		items = listOf("a", "c")
		flush()
		selected = "c"
		flush()
		items = listOf("d")
		flush()
		assertEquals(listOf("a", "b", "a", "c", "d"), log)
	}

	@Test
	fun aWriteWinsOverTheSourceChangesMadeBeforeIt() {
		var count by state(1)
		var written by derived { count }
		var read by derived { count }
		assertEquals(1, read)
		count = 2
		written = 10
		read = 20
		assertEquals(10, written)
		assertEquals(20, read)
		count = 3
		assertEquals(3, written)
		assertEquals(3, read)
	}

	@Test
	fun aWriteHoldsWhileTheSourceOfASourceStaysTheSame() {
		var count by state(1)
		val parity by derived { count % 2 }
		var label by derived { "$parity" }
		label = "kept"
		count = 3
		assertEquals("kept", label)
		count = 4
		assertEquals("0", label)
	}

	/** Without readers, a value whose scope left lets go of its sources, and only compares what it computes with what the write replaced. */
	@Test
	fun aWriteToADerivedValueOutlivesTheScopeThatCreatedIt() {
		var count by state(1)
		val creator = Scope()
		val shared = creator.run { derived { count * 2 } }
		creator.dispose()
		shared.value = 7
		assertEquals(7, shared.value)
		assertEquals(0, shared.computation.sourceCount())
		count = 2
		assertEquals(4, shared.value)
		count = 1
		assertEquals(2, shared.value)
	}

	@Test
	fun aWriteShowsDuringStaticRendering() {
		var count by state(1)
		var doubled by derived { count * 2 }
		reactive.detached = true
		try {
			doubled = 7
			assertEquals(7, doubled)
			count = 2
			assertEquals(4, doubled)
		} finally {
			reactive.detached = false
		}
	}

	@Test
	fun aLazyPropDefaultIsComputedOnceAndOnlyWhenTheParentGivesNothing() {
		var runs = 0
		val given = prop({ 5 }, lazy { ++runs })
		assertEquals(5, given())
		assertEquals(0, runs)
		val fallback = prop(null, lazy { ++runs })
		assertEquals(listOf(1, 1), listOf(fallback(), fallback()))
		assertEquals(1, runs)
	}

	@Test
	fun writingAnEqualValueDoesNothing() {
		var items by state(listOf(1, 2))
		effect { log += "$items" }
		items = listOf(1, 2)
		flush()
		assertEquals(listOf("[1, 2]"), log)
	}

	@Test
	fun aDerivedValueComputesOnlyWhenReadAfterAChange() {
		var count by state(1)
		var computed = 0
		val doubled by derived { computed++; count * 2 }
		assertEquals(0, computed)
		assertEquals(2, doubled)
		assertEquals(2, doubled)
		count = 2
		count = 3
		assertEquals(1, computed)
		assertEquals(6, doubled)
		assertEquals(2, computed)
	}

	@Test
	fun readersSeeEveryDerivedValueUpToDateAtOnce() {
		var count by state(1)
		val next by derived { count + 1 }
		val double by derived { count * 2 }
		effect { log += "$next $double" }
		count = 10
		flush()
		assertEquals(listOf("2 2", "11 20"), log)
	}

	@Test
	fun aDerivedValueThatStaysTheSameDoesNotRerunItsReaders() {
		var count by state(2)
		val even by derived { count % 2 == 0 }
		effect { log += "$even" }
		count = 4
		flush()
		count = 5
		flush()
		assertEquals(listOf("true", "false"), log)
	}

	@Test
	fun anEffectOnlyFollowsWhatItsLastRunRead() {
		var useFirst by state(true)
		var first by state("a")
		var second by state("b")
		effect { log += if (useFirst) first else second }
		useFirst = false
		flush()
		first = "ignored"
		flush()
		second = "c"
		flush()
		assertEquals(listOf("a", "b", "c"), log)
	}

	@Test
	fun eachRunDisposesWhatThePreviousOneCreated() {
		var outer by state(1)
		var inner by state("x")
		effect {
			val generation = outer
			onDispose { log += "dispose $generation" }
			Effect { log += "inner $generation $inner" }
		}
		outer = 2
		inner = "y"
		flush()
		assertEquals(listOf("inner 1 x", "dispose 1", "inner 2 y"), log)
	}

	@Test
	fun aBlockRunsBeforeTheEffectsInsideItSoAGoneChildNeverRuns() {
		var user by state<String?>("Ada")
		val present by derived { user != null }
		effect { if (present) Effect { log += user!!.uppercase() } }
		user = null
		flush()
		assertEquals(listOf("ADA"), log)
	}

	@Test
	fun aDisposedScopeStopsItsEffects() {
		var count by state(0)
		effect { log += "$count" }
		scope.dispose()
		count = 1
		flush()
		assertEquals(listOf("0"), log)
	}

	@Test
	fun blocksWaitForTheEffectsAndTheirCleanupRunsWithTheScope() {
		var count by state(0)
		scope.run {
			afterRender {
				log += "block $count"
				onDispose { log += "cleanup" }
			}
			Effect { log += "effect $count" }
		}
		flush()
		scope.dispose()
		assertEquals(listOf("effect 0", "block 0", "cleanup"), log)
	}

	/** What `effect { }` of a component does. */
	@Test
	fun aDeferredEffectRunsAfterTheOthersAndFollowsWhatItReads() {
		var query by state("a")
		var other by state(1)
		scope.run {
			Effect(deferred = true) {
				val current = query
				log += "run $current ${untracked { other }}"
				onDispose { log += "clean $current" }
			}
			Effect { log += "page $query" }
		}
		flush()
		other = 2
		flush()
		query = "b"
		flush()
		query = "c"
		scope.dispose()
		flush()
		assertEquals(listOf("page a", "run a 1", "page b", "clean a", "run b 2", "clean b"), log)
	}

	@Test
	fun onDisposeOutsideOfEveryScopeFails() {
		assertFailsWith<IllegalStateException> { onDispose { } }
	}

	@Test
	fun anEffectThatKeepsWritingWhatItReadsFailsThenRunsAgainAtItsNextChange() {
		var count by state(0)
		val next by derived { count + 1 }
		var runs = 0
		effect { runs++; if (next < 5000) count = next }
		var other by state("a")
		effect { log += other }
		assertEquals("An effect keeps changing the state it reads.", assertFailsWith<IllegalStateException> { flush() }.message)
		other = "b"
		flush()
		assertEquals(listOf("a", "b"), log)
		val before = runs
		count = 4999
		flush()
		assertEquals(before + 1, runs)
	}

	@Test
	fun aFailingEffectOrBlockDoesNotStopTheOthers() {
		var count by state(0)
		effect { if (count == 1) error("effect") }
		effect { log += "effect $count" }
		count = 1
		assertEquals("effect", assertFailsWith<IllegalStateException> { flush() }.message)
		scope.run {
			afterRender { error("block") }
			afterRender { log += "block" }
		}
		assertEquals("block", assertFailsWith<IllegalStateException> { flush() }.message)
		assertEquals(listOf("effect 0", "effect 1", "block"), log)
	}

	@Test
	fun everyCleanupRunsWhenOneFails() {
		val source = state(0)
		var count by source
		effect {
			log += "run $count"
			onDispose { error("first") }
			onDispose { log += "second" }
			Effect { log += "inner $count" }
		}
		count = 1
		assertEquals("first", assertFailsWith<IllegalStateException> { flush() }.message)
		assertEquals(listOf("run 0", "inner 0", "second", "run 1", "inner 1"), log)
		log.clear()
		assertEquals("first", assertFailsWith<IllegalStateException> { scope.dispose() }.message)
		assertEquals(listOf("second"), log)
		assertEquals(0, source.observerCount())
	}

	@Test
	fun anEffectThatFailsWhileAPageBuildsLetsTheRestBeBuilt() {
		var broken by state(true)
		building {
			effect {
				if (broken) error("first")
				log += "first"
			}
			effect { log += "second" }
		}
		assertEquals(listOf("second"), log)
		assertEquals("first", assertFailsWith<IllegalStateException> { flush() }.message)
		/** The failure is thrown once, and the effect follows what it read before it failed. */
		flush()
		broken = false
		flush()
		assertEquals(listOf("second", "first"), log)
		/** Outside of a build nothing would throw it later, so it throws at once. */
		assertEquals("now", assertFailsWith<IllegalStateException> { effect { error("now") } }.message)
	}

	@Test
	fun aBuildThatThrowsLeavesNoFailureForTheNextPass() {
		var count by state(0)
		val failure = assertFailsWith<IllegalStateException> {
			building {
				effect { error("effect") }
				error("script")
			}
		}
		assertEquals("script", failure.message)
		effect { log += "$count" }
		count = 1
		flush()
		assertEquals(listOf("0", "1"), log)
	}

	@Test
	fun anEffectThatFailsInsideAnotherOneLetsItFinish() {
		var shown by state(false)
		effect {
			if (!shown) return@effect
			Effect { error("inner") }
			log += "outer done"
		}
		shown = true
		assertEquals("inner", assertFailsWith<IllegalStateException> { flush() }.message)
		assertEquals(listOf("outer done"), log)
	}

	@Test
	fun aDerivedValueThatThrowsRecoversAndRunsItsReadersAgain() {
		var divisor by state(1)
		val quotient by derived { 100 / divisor }
		effect { log += "$quotient" }
		divisor = 0
		assertFailsWith<ArithmeticException> { flush() }
		divisor = 4
		flush()
		divisor = 5
		flush()
		assertEquals(listOf("100", "25", "20"), log)
	}

	@Test
	fun anEffectThatFirstReadsAFailingDerivedValueFollowsItAfterwards() {
		var show by state(false)
		var divisor by state(0)
		val quotient by derived { 100 / divisor }
		effect { log += if (show) "$quotient" else "hidden" }
		show = true
		assertFailsWith<ArithmeticException> { flush() }
		divisor = 2
		flush()
		assertEquals(listOf("hidden", "50"), log)
	}

	@Test
	fun anEffectThatWritesWhatItReadsRunsUntilTheValueSettles() {
		var count by state(0)
		effect {
			log += "$count"
			if (count < 3) count++
		}
		flush()
		assertEquals(listOf("0", "1", "2", "3"), log)
	}

	@Test
	fun aCleanupDoesNotSubscribeTheEffect() {
		var count by state(0)
		var other by state("a")
		effect {
			log += "$count"
			onDispose { log += "cleanup $other" }
		}
		count = 1
		flush()
		other = "b"
		flush()
		assertEquals(listOf("0", "cleanup a", "1"), log)
	}

	/** Nothing disposes a value made outside of every scope, so its last reader has to let it go. */
	@Test
	fun aDerivedValueMadeOutsideOfEveryScopeLetsGoWithItsLastReader() {
		val prefix = state("a")
		var shown by state(listOf<Derived<String>>())
		effect { log += shown.joinToString { it.value } }
		val kept = derived { prefix.value + "kept" }
		repeat(3) {
			shown = listOf(kept, derived { prefix.value + it })
			flush()
		}
		assertEquals(2, prefix.observerCount())
		shown = emptyList()
		flush()
		assertEquals(0, prefix.observerCount())
		/** A read outside of every effect, such as one of a handler, doesn't subscribe it again for good. */
		assertEquals("akept", kept.value)
		assertEquals(0, prefix.observerCount())
		/** It subscribes again, and computes with what changed while nothing read it. */
		prefix.value = "b"
		shown = listOf(kept)
		flush()
		assertEquals("bkept", log.last())
	}

	@Test
	fun aChainOfDerivedValuesStopsAtTheFirstOneThatStaysTheSame() {
		var count by state(2)
		var labels = 0
		val parity by derived { count % 2 }
		val label by derived { labels++; if (parity == 0) "even" else "odd" }
		effect { log += label }
		count = 4
		flush()
		assertEquals(1, labels)
		count = 5
		flush()
		assertEquals(listOf("even", "odd"), log)
		assertEquals(2, labels)
	}

	@Test
	fun aDisposedScopeLeavesNoSubscription() {
		val source = state(1)
		var count by source
		scope.run {
			val doubled by derived { count * 2 }
			val quadrupled by derived { doubled * 2 }
			Effect { log += "$quadrupled"; Effect { log += "$doubled $count" } }
		}
		assertEquals(2, source.observerCount())
		scope.dispose()
		assertEquals(0, source.observerCount())
	}

	@Test
	fun aBoundPropWritesThroughTheParent() {
		var parent by state(1)
		var bound by bindable({ parent }) { { value: Int -> parent = value.coerceAtMost(5) } }
		bound = 3
		assertEquals(3, bound)
		/** The parent decides: a clamped write reads back clamped. */
		bound = 9
		assertEquals(5, bound)
		parent = 1
		assertEquals(1, bound)
	}

	@Test
	fun anUnboundPropKeepsAWriteUntilTheParentChanges() {
		var parent by state(1)
		var local by bindable({ parent }, null)
		effect { log += "$local" }
		local = 7
		flush()
		parent = 2
		flush()
		parent = 1
		flush()
		assertEquals(listOf("1", "7", "2", "1"), log)
	}

	@Test
	fun writingAnUnboundPropTheValueItHasRunsNothing() {
		var local by bindable({ 1 }, null)
		effect {
			log += "$local"
			local = local
		}
		flush()
		assertEquals(listOf("1"), log)
	}

	@Test
	fun anUnboundPropKeepsAWriteWhileTheParentPassesTheSameValue() {
		var count by state(1)
		var local by bindable({ count > 0 }, null)
		effect { log += "$local" }
		local = false
		flush()
		count = 2
		flush()
		assertEquals(listOf("true", "false"), log)
	}
}
