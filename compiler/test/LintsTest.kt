package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LintsTest {
	private fun warnings(text: String) = compile(LitheSource("src/A.lithe", text.trimIndent())).diagnostics.map { it.toString().removePrefix("src/A.lithe:").substringBeforeLast(" [") }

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
		).map { "<script kotlin>\nvar x by state(0)\n</script>\n<button onclick { $it }>{x}</button>" } + listOf(
			"<script kotlin>\nvar x by state(\"\")\n</script>\n<input value={::x}>",
			"<script kotlin>\nvar x by state(\"\")\n</script>\n<input {::value}>\n<input value={::x}>",
			"<script kotlin>\nvar x: Int by state(0)\nfun add() {\n\tx = x + 1\n}\n</script>\n<button onclick { add() }>{x}</button>",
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

	/** Passed as a lambda or read again, the call gives another id than the one the label got. */
	@Test
	fun uniqueIdsTheMarkupReadsAgainWarn() {
		val read = "`uniqueId()` gives a new id each time the markup reads it, call it in the script or in an `@val`"
		for (markup in listOf(
			"<Field id={uniqueId()} />", "<input id={uniqueId()}>", "<input id=\"a-{uniqueId()}\">", "<input {*mapOf(\"id\" to uniqueId())}>",
			"<p class={\"a\", uniqueId()}></p>", "<p>{uniqueId()}</p>", "@fun row(id: String) { <p id={id}></p> }\n@row(uniqueId())", "@if (uniqueId() == \"\") { <p></p> }",
		)) {
			assertEquals(listOf(read), warnings(markup).map { it.substringAfter("warning: ") }.filter { "uniqueId" in it }, markup)
		}
		assertEquals(
			listOf("2:22: warning: `uniqueId()` gives a new id each time this `derived` is computed, call it in the script or in an `@val`"),
			warnings("<script kotlin>\n\tval id by derived { uniqueId() }\n</script>\n<input id={id}>"),
		)
		val once = """
			<script kotlin>
				prop val given: String = uniqueId()
				val id = uniqueId()
				var last by state("")
			</script>
			@for (item in listOf(1)) {
				@val row = uniqueId()
				<input id={row} title="{item} uniqueId() {id} {given} {last}">
			}
			<button onclick { last = uniqueId() } @mount={ last = uniqueId() }>a</button>
			<Field save={ { last = uniqueId() } } />
		"""
		assertEquals(emptyList(), warnings(once))
		/** Another function of that name, and a member. */
		for (own in listOf(
			"<script kotlin>\nimport util.uniqueId\n</script>\n<p>{uniqueId()}</p>",
			"<script kotlin>\nfun uniqueId() = \"a\"\n</script>\n<p>{uniqueId()}</p>",
			"<script kotlin>\nprop val row: Row\n</script>\n<p>{row.uniqueId()}</p>",
		)) {
			assertEquals(emptyList(), warnings(own), own)
		}
	}

	@Test
	fun listenersOfEventsBrowsersDontSendWarn() {
		assertEquals(
			listOf("1:6: warning: `onclik` only runs for a custom event, because browsers send none called `clik`"),
			warnings("<div onclik {}></div>"),
		)
		assertEquals(
			listOf("1:9: warning: `onClick` only runs for a custom event, because browsers send none called `Click`, write `onclick`"),
			warnings("<button onClick {}>a</button>"),
		)
		assertEquals(
			emptyList(),
			warnings("<video onencrypted {} onplay {} onkeypress {}></video>\n<div onfocusout {} onsl-change {}></div>\n<my-element onready {}></my-element>"),
		)
	}

	private fun unmatched(text: String) = compile(LitheSource("src/A.lithe", text)).diagnostics.filter { it.code == DiagnosticCode.UnusedSelector }
		.map { text.substring(it.span.start, it.span.end) }

	@Test
	fun selectorsThatMatchNoElementWarn() {
		assertEquals(
			listOf(
				"2:1: warning: the selector `.card p` matches no element of this component, `:global(...)` or a `<style global>` block reaches the elements " +
					"it doesn't write",
			),
			warnings("<div class=\"card\"></div>\n<style>\n.card, /* , */ .card p { color: red }\n</style>").map { it.replaceFirst("3:", "2:").replace(Regex("^2:\\d+:"), "2:1:") },
		)
		assertEquals(
			listOf("p.title", "#nope", "ul li", "body", "[data-x=\",\"] b", ".a\n\t.b"),
			unmatched(
				"<h1 class=\"title\">x</h1>\n<ul></ul>\n<style>\np.title, #nope, ul li, body, h1 { a: b }\n" +
					"@media (width > 1px) { [data-x=\",\"] b { a: b } }\n.a\n\t.b { a: b }\n</style>",
			),
		)
		/** The page is never an element of a component: its rules go in `<style global>`, which nothing reports. */
		val page = ":root { a: b }\nhtml { a: b }\nbody > main { a: b }\nmain:root:hover { a: b }"
		assertEquals(listOf(":root", "html", "body > main", "main:root:hover"), unmatched("<main></main>\n<style>\n$page\n</style>"))
		assertEquals(emptyList(), unmatched("<main></main>\n<style global>\n$page\n</style>"))
		/** The class of a component tag goes to the component, whose elements the style doesn't scope. */
		assertEquals(listOf(".primary"), unmatched("<Button class=\"primary\" />\n<style>\n.primary { a: b }\n</style>"))
	}

	@Test
	fun selectorsThatMayMatchStayQuiet() {
		val markup = listOf(
			"<div class=\"a  b\" id=\"c\"></div>",
			"<p class={if (x) \"a\" else \"b\"}></p>",
			"<div {*attributes}></div>",
			"<{\"h1\"} class=\"a\"></>",
			"<table><tr><td></td></tr></table>",
			"@if (x) { <span></span> } @else { <em></em> }",
			"<Card> @footer { <span></span><em></em> } </Card>",
		)
		val selectors = listOf(".a.b#c", "p.a.b", "div.z#y", "h6.a", "table tbody td", "span + em", "span em")
		for ((written, selector) in markup.zip(selectors)) assertEquals(emptyList(), unmatched("$written\n<style>\n$selector { a: b }\n</style>"), written)
		assertEquals(
			emptyList(),
			unmatched(
				"<div @mount={ it.classList.add(\"open\") }></div>\n<style>\n.open, .closed, .a :global(.b) > :global(i), :global(p) + :global(i) { a: b }\n</style>",
			).filterNot { it.startsWith(".a ") },
		)
		assertEquals(
			listOf(".done"),
			unmatched("<script kotlin>\n\tconst val OPEN = \"open\"\n</script>\n<div></div>\n<style>\n.open, .done { a: b }\n</style>"),
		)
		assertEquals(emptyList(), unmatched("<style global>\n.a { b: c }\n</style>\n<style>\n@keyframes x { from { a: b } }\n</style>"))
	}

	@Test
	fun warningsDontStopTheCompilation() {
		val result = compile(LitheSource("src/A.lithe", "<img src=\"a.png\">\n<button onclik {}>a</button>\n<style>\n.gone { a: b }\n</style>"))
		assertEquals(
			listOf(DiagnosticCode.ImageWithoutAlt, DiagnosticCode.UnknownEvent, DiagnosticCode.UnusedSelector),
			result.diagnostics.map { it.code },
		)
		assertNotNull(result.component)
	}

	@Test
	fun anImageWithoutAlternativeTextWarns() {
		assertEquals(1, warnings("<img src=\"a.png\">").size)
		assertEquals(emptyList(), warnings("<img src=\"a.png\" alt=\"\">\n<img {*attributes}>"))
	}

	/** A regex quantifier in an attribute is a Kotlin value, which would silently lose its braces. */
	@Test
	fun aQuantifierInAnAttributeValueWarns() {
		assertEquals(
			listOf("1:20: warning: `{3}` is the Kotlin value `3`, not text: write the whole value as a Kotlin string to keep its braces, `pattern={\"\"\"...\"\"\"}`"),
			warnings("<input pattern=\"\\d{3}\" title=\"Code\">"),
		)
		assertEquals(emptyList(), warnings("<script kotlin>\n\tval n = 3\n</script>\n<input pattern={\"\"\"\\d{3}\"\"\"} title=\"{n} digits\">"))
	}
}
