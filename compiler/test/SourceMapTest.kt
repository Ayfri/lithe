package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SourceMapTest {
	private val source = LitheSource(
		"src/A.lithe",
		"""
		<script kotlin>
			import ui.Table
			prop val title: Titel
			var count by state(0)
			val total by derived {
				count + offset // all of them
			}
		</script>

		<p class={"row", tone}>{count} of {limit}</p>
		<button onclick { count = nope }>x</button>
		@if (count > max) { <b></b> }
		<Table items={rows} sortt="name">
			@row { user -> <td>{user.nme}</td> }
		</Table>
		@val twice = count * factor
		@fun double(value: Int, size: Int) { }
		@double(first, size = second)
		""".trimIndent(),
	)

	private val mapping = CompileOptions(sourceMaps = true)

	@Test
	fun sourceMapsAreOffByDefaultAndLeaveTheKotlinAsItIs() {
		val plain = compile(source).component!!
		val mapped = compile(source, mapping).component!!
		assertNull(plain.jsMap)
		assertNull(plain.jvmMap)
		assertEquals(mapped.js, plain.js)
		assertEquals(mapped.jvm, plain.jvm)
	}

	/** The source position behind the first [code] of the generated file, [after] characters in. */
	private fun position(code: String, output: String, map: SourceMap, after: Int = 0): Position {
		val index = output.indexOf(code)
		check(index >= 0) { "$code is not in\n$output" }
		val before = output.substring(0, index + after)
		return map.position(before.count { it == '\n' } + 1, before.length - before.lastIndexOf('\n'))
	}

	private fun expected(code: String, after: Int = 0) = source.position(source.content.indexOf(code).also { check(it >= 0) { code } } + after)

	@Test
	fun everyPieceOfKotlinMapsBackToItsColumn() {
		val result = compile(source, mapping)
		assertEquals(emptyList(), result.diagnostics.filterNot { it.warning }.map { it.toString() })
		val component = result.component!!
		for ((output, map) in listOf(component.js to component.jsMap!!, component.jvm to component.jvmMap!!)) {
			for (name in listOf("Titel", "offset", "tone", "limit", "max", "rows", "nme", "factor", "first", "second", "ui.Table")) {
				assertEquals(expected(name), position(name, output, map), "$name in\n$output")
			}
		}
		assertEquals(expected("nope"), position("nope", component.js, component.jsMap))
	}

	@Test
	fun aPlaceOfTheSourceGoesToTheKotlinThatCopiesIt() {
		val component = compile(source, mapping).component!!
		val (output, map) = component.js to component.jsMap!!
		val lines = output.lines()
		for (name in listOf("total", "offset", "tone", "nme", "factor")) {
			val place = map.generated(source.content.indexOf(name))!!
			assertEquals(name, lines[place.line - 1].substring(place.column - 1).take(name.length), name)
			/** And back. */
			assertEquals(expected(name), map.position(place.line, place.column))
		}
		/** Markup isn't copied anywhere. */
		assertNull(map.generated(source.content.indexOf("<p class")))
	}

	@Test
	fun whatTheCompilerWritesAroundTheCodeMapsToWhatItComesFrom() {
		val component = compile(source, mapping).component!!
		val (output, map) = component.js to component.jsMap!!
		/** A component and an argument it doesn't have, which Kotlin reports on their names. */
		assertEquals(expected("Table items"), position("Table(", output, map))
		assertEquals(expected("sortt"), position("sortt = ", output, map))
		/** The end of a call, where Kotlin reports a missing argument. */
		val end = output.indexOf("\n\t)", output.indexOf("Table(")) + 2
		assertEquals(expected("<Table items"), position(output.substring(end - 2), output, map, after = 2))
		assertEquals(expected("@double(first"), position("double({", output, map))
		assertEquals(expected("size = second"), position("size = ", output, map))
	}
}
