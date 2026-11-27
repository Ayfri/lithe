package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
		assertNull(component.inert)
	}

	@Test
	fun anInertComponentNamesWhatItRenders() {
		val component = compiled(
			"""
			<script kotlin>
				prop val title: String = "none"
				prop val children: @Markup () -> Unit
				/** Only constants. */
				val year = 2026
				val next = year + 1
			</script>
			<!-- comment -->
			<head><title>{title}</title></head>
			@if (next > year) { <Card title="x" year={next}><Badge /></Card> }
			@val label = title + "!"
			<p class={"a", label} style={"color" to "red"}>@children()</p>
			""",
		)
		/** The `to` of the style entry is an infix call. */
		assertNull(component.inert)
		val inert = compiled(
			"""
			<script kotlin>
				prop val title: String = "none"
				prop val children: @Markup () -> Unit
				val year = 2026
				val next = year + 1
			</script>
			<head><title>{title}</title></head>
			@if (next > year) { <Card title="x" year={next}><Badge /></Card> }
			@val label = title + "!"
			<p class={"a", label}>@children()</p>
			""",
		)
		assertEquals(setOf("Card", "Badge"), inert.inert)
	}

	@Test
	fun anythingThatCanChangeOrRunNeedsTheBrowser() {
		val interactive = listOf(
			"<script kotlin>\nvar count by state(0)\n</script>",
			"<script kotlin>\nval now = clock()\n</script>",
			"<script kotlin>\nmount { }\n</script>",
			"<script kotlin>\nfun f() {}\n</script>",
			"<script kotlin>\nvar plain = 1\n</script>",
			"<script kotlin>\nprop var value: Int\n</script>",
			"<script kotlin>\nprop val value: Int = random()\n</script>",
			"<button @click={ }>x</button>",
			"<p @mount={ }>x</p>",
			"<p>{Shared.count}</p>",
			"@for (x in listOf(1)) { <p>x</p> }",
			"@key (1) { <p>x</p> }",
			"@await (load()) { <p>x</p> }",
			"<p>a</p>\n<style>\n\tp { color: \$colour; }\n</style>",
		)
		for (text in interactive) assertNull(compiled(text).inert, text)
	}
}
