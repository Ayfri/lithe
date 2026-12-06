package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScriptParserTest {
	private class Parsed(text: String) {
		val source = LitheSource("a.lithe", text)
		val diagnostics = Diagnostics(source)
		val script = ScriptParser(source.content, KotlinScanner(source.content, diagnostics), diagnostics).parse(Span(0, source.content.length))
		val errors get() = diagnostics.list.map { it.toString() }
	}

	@Test
	fun propTypesAndDefaultsSplitAtTheFirstTopLevelEquals() {
		val parsed = Parsed(
			"""
			prop val select: (event: SelectEvent) -> Any? = {}
			prop var row: @Markup (User) -> Unit
			prop val map: Map<String, String?> = emptyMap()
			prop val action: () -> Unit = {
				println("a = b")
			}
			""".trimIndent()
		)
		assertEquals(emptyList(), parsed.errors)
		val props = parsed.script.props
		assertEquals(listOf("select", "row", "map", "action"), props.map { it.name })
		assertEquals(listOf(false, true, false, false), props.map { it.mutable })
		assertEquals("(event: SelectEvent) -> Any?", props[0].type.code)
		assertEquals("{}", props[0].default?.code)
		assertEquals("@Markup (User) -> Unit", props[1].type.code)
		assertNull(props[1].default)
		assertEquals("Map<String, String?>", props[2].type.code)
		assertEquals("{\n\tprintln(\"a = b\")\n}", props[3].default?.code)
	}

	/** An island, a rest prop or a markup prop read the type on its own, which a comment would end in the middle of the code written around it. */
	@Test
	fun theCommentThatEndsAPropLineIsNeitherItsTypeNorItsDefault() {
		val parsed = Parsed(
			"""
			prop val title: String // shown = in the header
			prop val footer: (@Markup () -> Unit)? /* optional */
			prop var count: Int = 0 // starts at 0
			prop val label: String = "a // b" // not a comment inside
			""".trimIndent()
		)
		assertEquals(emptyList(), parsed.errors)
		val props = parsed.script.props
		assertEquals(listOf("String", "(@Markup () -> Unit)?", "Int", "String"), props.map { it.type.code })
		assertEquals(listOf(null, null, "0", "\"a // b\""), props.map { it.default?.code })
	}

	@Test
	fun otherCodeIsKeptVerbatimInOneChunkBetweenProps() {
		val parsed = Parsed("prop val a: Int\nval prop = 1\nprop(1)\nval raw = \"\"\"\n    keep\n  \"\"\"\nprop val b: Int")
		assertEquals(emptyList(), parsed.errors)
		assertEquals(listOf("a", "b"), parsed.script.props.map { it.name })
		assertEquals(listOf("val prop = 1\nprop(1)\nval raw = \"\"\"\n    keep\n  \"\"\""), parsed.script.chunks.map { it.code })
	}

	@Test
	fun importsGoAtTheTopOnly() {
		val parsed = Parsed("import a.b.C\nimport d.E as F\nval x = 1\nimport g.H")
		assertEquals(listOf("C", "F"), parsed.script.imports.map { it.simpleName })
		assertEquals(listOf("a.lithe:4:1: imports go at the top of `<script kotlin>`"), parsed.errors)
	}

	@Test
	fun commentsAroundImportsAreNotCode() {
		val parsed = Parsed("/** Doc\n * lines */\n// note\nimport a.b.C // trailing\nimport d.E /* why */;")
		assertEquals(emptyList(), parsed.errors)
		assertEquals(listOf("C", "E"), parsed.script.imports.map { it.simpleName })
	}

	@Test
	fun continuationLineAfterAPropIsAnError() {
		val parsed = Parsed("prop val a: String = x\n\t.trim()\nprop val b: Int = (1\n\t+ 2)\nprop val c: Int = 1\n// note")
		assertEquals(listOf("a.lithe:2:2: the default value continues on the next line, wrap it in parentheses"), parsed.errors)
	}

	@Test
	fun propsInNestedBlocksAndPackagesAreErrors() {
		val parsed = Parsed("package x.y\nfun f() {\n\tprop val a: Int = 1\n}\nval s = \"\"\"\nprop val inString\n\"\"\"")
		assertEquals(
			listOf(
				"a.lithe:1:1: `package` isn't possible in `<script kotlin>` because the package comes from the folder of the file",
				"a.lithe:3:2: props are declared at the top level",
			),
			parsed.errors,
		)
		assertTrue(parsed.script.props.isEmpty())
	}
}
