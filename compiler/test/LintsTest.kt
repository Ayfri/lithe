package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LintsTest {
	private fun warnings(text: String) = compile(LitheSource("src/A.lithe", text.trimIndent())).diagnostics.map { it.toString().removePrefix("src/A.lithe:") }

	@Test
	fun unusedPropsAndDeclarationsWarn() {
		assertEquals(
			listOf(
				"2:2: warning: the prop `title` is never used",
				"3:2: warning: `draft` is never used",
				"4:2: warning: `unused` is never used",
			),
			warnings("<script kotlin>\n\tprop val title: String\n\tvar draft by state(\"\")\n\tfun unused() {}\n</script>"),
		)
	}

	@Test
	fun everyKindOfUseCounts() {
		val text = """
			<script kotlin>
				prop val children: @Markup () -> Unit
				val view: @Markup (Int) -> Unit = {}
				val colour = "red"
				var input by ref<web.html.HTMLInputElement>()
				val (first, second) = 1 to 2
				operator fun Int.getValue(thisRef: Any?, property: Any?) = this
				fun format() = "x"
			</script>
			<p style={colour}>@children() {format()}</p>
			<input @ref={input}>
			<view {first} />
		"""
		assertEquals(emptyList(), warnings(text))
	}

	@Test
	fun aStateNothingWritesWarns() {
		val written = listOf(
			"x = 1", "x += 1", "x -= 1", "x++", "++x", "--x",
		).map { "<script kotlin>\nvar x by state(0)\n</script>\n<button @click={$it}>{x}</button>" } + listOf(
			"<script kotlin>\nvar x by state(\"\")\n</script>\n<input value={::x}>",
			"<script kotlin>\nvar x by state(\"\")\n</script>\n<input {::value}>\n<input value={::x}>",
			"<script kotlin>\nvar x: Int by state(0)\nfun add() {\n\tx = x + 1\n}\n</script>\n<button @click={add()}>{x}</button>",
		)
		for (text in written) assertEquals(emptyList(), warnings(text).filter { "never assigned" in it }, text)
		for (reads in listOf("x", "x == 1", "x != 1", "x <= 1", "x.toString()")) {
			assertEquals(
				listOf("2:1: warning: `x` is never assigned or bound, so it never changes and a `val` without `state` is enough"),
				warnings("<script kotlin>\nvar x by state(0)\n</script>\n<p>{$reads}</p>"),
				reads,
			)
		}
	}

	@Test
	fun listenersOfEventsBrowsersDontSendWarn() {
		assertEquals(
			listOf("1:6: warning: `@clik` only runs for a custom event, because browsers send none called `clik`"),
			warnings("<div @clik={}></div>"),
		)
		assertEquals(
			listOf("1:9: warning: `@onClick` only runs for a custom event, because browsers send none called `onClick`, write `@click`"),
			warnings("<button @onClick={}></button>"),
		)
		assertEquals(
			emptyList(),
			warnings("<video @encrypted={} @play={} @keypress={}></video>\n<div @focusout={} @sl-change={}></div>\n<my-element @ready={}></my-element>"),
		)
	}

	@Test
	fun warningsDontStopTheCompilation() {
		val result = compile(LitheSource("src/A.lithe", "<img src=\"a.png\">\n<button @onClick={}></button>"))
		assertEquals(listOf(true, true), result.diagnostics.map { it.warning })
		assertNotNull(result.component)
	}

	@Test
	fun anImageWithoutAlternativeTextWarns() {
		assertEquals(1, warnings("<img src=\"a.png\">").size)
		assertEquals(emptyList(), warnings("<img src=\"a.png\" alt=\"\">\n<img {*attributes}>"))
	}
}
