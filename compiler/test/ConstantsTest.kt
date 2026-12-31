package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class ConstantsTest {
	private fun compiled(text: String) = compile(LitheSource("src/A.lithe", text.trimIndent())).let { result ->
		checkNotNull(result.component) { result.diagnostics.joinToString("\n") }
	}

	@Test
	fun literalsAndKnownNamesJoinedByOperatorsAreConstant() {
		val names = setOf("a", "b")
		val constant = listOf(
			"1", "-1.5e3", "0xFF", "1_000L", "\"text\"", "\"a \\\" \\\$ quote\"", "'c'", "'\\n'", "true", "null", "a", "a + b * 2", "(a - 1) / b",
			"!a && b || a != null", "a ?: \"none\"", "a!!", "1, a",
		)
		for (code in constant) assertEquals(true, Constants.isConstant(code, names::contains), code)
	}

	@Test
	fun whatCouldReadStateOrRunCodeIsNot() {
		val names = setOf("a", "b")
		val changing = listOf(
			"c", "a.length", "a?.b", "f()", "a()", "a(1)", "(a)(1)", "\"x\"()", "a b", "a to b", "\"\$a\"", "\"\${f()}\"", "\"\"\"raw\"\"\"", "a[0]",
			"listOf(1)", "if (a) 1 else 2", "a as Int", "a is Int", "{ a }", "a::b", "1..2", "x = 1", "a // c",
		)
		for (code in changing) assertEquals(false, Constants.isConstant(code, names::contains), code)
	}

	/** Java matches a repeated group by recursion, which a long SVG path or data URI overflowed. */
	@Test
	fun aLongStringCompiles() {
		val path = "M0 0L1 1".repeat(20_000)
		assertEquals(true, Constants.isConstant("\"$path\"") { false })
		assertEquals(true, Constants.isConstant("\"${"\\n".repeat(20_000)}\"") { false })
		compiled("<script kotlin>\n\tval path = \"$path\"\n</script>\n<p title={\"$path\"}>{path}</p>")
	}

	@Test
	fun onlyConstantTextsAndAttributesLoseTheirLambda() {
		val component = compiled(
			"""
			<script kotlin>
				import model.format
				val name = "Lithe" // a comment
				val shout = name + "!"
				val formatted = format(name)
				var count by state(0)
			</script>
			<p title={shout} data-name={name} lang="en {name}">Hello {name}</p>
			<p title={formatted} data-count={count}>{formatted}</p>
			@for (name in listOf("a")) {
				<b title={name}>{name}</b>
			}
			""",
		)
		val js = component.js
		assertContains(js, "attr(\"title\", attributeValue(shout))")
		assertContains(js, "attr(\"data-name\", textOrNull(name))")
		assertContains(js, "attr(\"lang\", \"en \${textOf(name)}\")")
		assertContains(js, "Text(\"Hello \${textOf(name)}\")")
		assertContains(js, "attrValue(\"title\") { formatted }")
		assertContains(js, "Text { textOf(formatted) }")
		/** The loop variable hides the constant. */
		assertContains(js, "attrValue(\"title\") { name }")
		assertContains(js, "Text { textOf(name) }")
	}
}
