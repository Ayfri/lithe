package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class StatementsTest {
	private fun statements(code: String): List<Statement> {
		val diagnostics = Diagnostics(LitheSource("A.lithe", code))
		return Statements(code, KotlinScanner(code, diagnostics)).split(Kotlin(code, Span(0, code.length)))
	}

	@Test
	fun statementsEndWhereKotlinEndsThem() {
		val split = statements(
			"val a = 1 +\n  2\nval b = list\n  .map { it }\n/** Doc */\n@Suppress(\"x\")\nfun c() = Unit\nif (a > 0) b()\nelse c()\ncount++\nval d =\n  e",
		)
		assertEquals(
			listOf(
				"val a = 1 +\n  2", "val b = list\n  .map { it }", "/** Doc */\n@Suppress(\"x\")\nfun c() = Unit", "if (a > 0) b()\nelse c()", "count++", "val d =\n  e",
			),
			split.map { it.code.code },
		)
	}

	/** A large commented out section overflowed the stack, as did a long annotation. */
	@Test
	fun longCommentsAndAnnotationsStayWithTheirStatement() {
		val comments = "// val gone = 1\n".repeat(5_000)
		val split = statements("$comments@Suppress(\"${"a".repeat(20_000)}\")\nval kept = 2")
		assertEquals(listOf(listOf("kept")), split.map { it.declares })
	}

	@Test
	fun longTypeParametersAreSkippedToTheName() {
		val parameters = List(3_000) { "T$it" }.joinToString()
		assertEquals(listOf("f"), statements("fun <$parameters> f() = 1").single().declares)
	}

	@Test
	fun aLongRowOfCommentsAtTheTopOfTheScriptCompiles() {
		assertNotNull(compile(LitheSource("src/A.lithe", "<script kotlin>\n\t${"/**/".repeat(10_000)}\n\tval a = 1\n</script>\n<p>{a}</p>")).component)
	}

	@Test
	fun aCommentOrAnAnnotationDoesNotCutAStatementThatGoesOn() {
		val split = statements("val a = list\n// only the visible ones\n.filter { it }\nval b = 1 +\n// it's the offset\n2\n// last")
		assertEquals(
			listOf("val a = list\n// only the visible ones\n.filter { it }", "val b = 1 +\n// it's the offset\n2", "// last"),
			split.map { it.code.code },
		)
	}

	@Test
	fun declarationsGiveTheirNames() {
		val split = statements(
			"var x by state(0)\nval (a, b) = pair\nprivate suspend fun <T : Comparable<T>> List<T>.largest() = max()\ndata class P(val y: Int)\nrun()",
		)
		assertEquals(listOf(listOf("x"), listOf("a", "b"), listOf("largest"), listOf("P"), emptyList()), split.map { it.declares })
	}

	@Test
	fun stateDeclarationsAreReadFromKotlinFiles() {
		val states = stateDeclarations(
			"""
			package a

			import io.github.ayfri.lithe.state

			var shared by state(0)
			// var commented by state(0)
			val text = "var quoted by state(0)"

			object Settings {
				var volume by state(30)
				var title = "x"
				val double by derived { volume * 2 }
			}

			@Suppress("x")
			data class Form(val id: Int = run { 1 }) : Base({ }) {
				var name: String by state("")

				class Field {
					internal var value by state<String?>(null)
				}

				fun reset() {
					var local by state("")
				}
			}
			""".trimIndent(),
		)
		assertEquals(setOf("shared"), states.topLevel)
		assertEquals(setOf("Settings"), states.objects)
		assertEquals(mapOf("Settings" to setOf("volume"), "Form" to setOf("name"), "Field" to setOf("value")), states.classes)
	}
}
