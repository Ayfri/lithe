package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertEquals

class StatementsTest {
	private fun statements(code: String): Pair<Statements, List<Statement>> {
		val diagnostics = Diagnostics(LitheSource("A.lithe", code))
		val statements = Statements(code, KotlinScanner(code, diagnostics))
		return statements to statements.split(Kotlin(code, Span(0, code.length)))
	}

	@Test
	fun statementsEndWhereKotlinEndsThem() {
		val split = statements(
			"val a = 1 +\n  2\nval b = list\n  .map { it }\n/** Doc */\n@Suppress(\"x\")\nfun c() = Unit\nif (a > 0) b()\nelse c()\ncount++\nval d =\n  e",
		).second
		assertEquals(
			listOf(
				"val a = 1 +\n  2", "val b = list\n  .map { it }", "/** Doc */\n@Suppress(\"x\")\nfun c() = Unit", "if (a > 0) b()\nelse c()", "count++", "val d =\n  e",
			),
			split.map { it.code.code },
		)
	}

	@Test
	fun declarationsGiveTheirNames() {
		val split = statements(
			"var x by state(0)\nval (a, b) = pair\nprivate suspend fun <T : Comparable<T>> List<T>.largest() = max()\ndata class P(val y: Int)\nrun()",
		).second
		assertEquals(listOf(listOf("x"), listOf("a", "b"), listOf("largest"), listOf("P"), emptyList()), split.map { it.declares })
	}

	@Test
	fun theCleanupLambdaOfABlockIsSeparatedFromTheLineBeforeIt() {
		val (statements, split) = statements("mount {\n\tobserver.observe(x)\n\t{ observer.disconnect() }\n}\neffect(a) {\n\t{ done() }\n}")
		assertEquals("mount {\n\tobserver.observe(x)\n\t;{ observer.disconnect() }\n}", statements.separateCleanup(split[0]))
		/** A block that is only the cleanup needs no separator. */
		assertEquals("effect(a) {\n\t{ done() }\n}", statements.separateCleanup(split[1]))
	}
}
