package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EmitterTest {
	private fun compiled(text: String): CompiledComponent {
		val result = compile(LitheSource("src/ui/A.lithe", text.trimIndent()))
		assertEquals(emptyList(), result.diagnostics.map { it.toString() })
		return result.component!!
	}

	private fun errors(text: String) = compile(LitheSource("src/A.lithe", text.trimIndent())).diagnostics.map { it.toString() }

	@Test
	fun propsBecomeAccessorsAndBindablePropsAlsoTakeACallback() {
		val js = compiled(
			"""
			<script kotlin>
				prop val object: String
				prop var value: Int = 0 // note
				prop val select: (name: String) -> Any? = {}
			</script>
			""",
		).js
		assertContains(compiled("<script kotlin>\nprop val `in`: String\n</script>").js, "\t`in`: () -> String,")
		assertEquals(1, errors("<script kotlin>\nprop val a-b: String\n</script>").size)
		assertEquals(1, errors("<script kotlin>\nprop val 1: String\n</script>").size)
		assertContains(js, "package ui\n")
		assertContains(
			js,
			"context(_: Ui)\nfun A(\n\t`object`: () -> String,\n\tvalue: (() -> Int)? = null,\n\tonValueChange: (() -> (Int) -> Unit)? = null,\n" +
				"\tselect: (() -> (name: String) -> Any?)? = null,\n) {",
		)
		assertContains(js, "val `object`: String by `object`")
		assertContains(js, "var value: Int by bindable(prop(value) { 0 // note\n }, onValueChange)")
		assertContains(js, "val select: (name: String) -> Any? by prop(select) { {} }")
	}

	@Test
	fun markupPropsReceiveAccessors() {
		val js = compiled(
			"""
			<script kotlin>
				prop val items: List<String>
				prop val row: @Markup (index: Int, Map<String, Int>) -> Unit
				prop val footer: (@Markup () -> Unit)? = null
			</script>

			@for ((index, item) in items.withIndex().toList(), key = index) {
				@row(index, mapOf(item to index, "a,b" to 0))
			}
			@footer
			""",
		).js
		assertContains(js, "row: () -> (index: () -> Int, () -> Map<String, Int>) -> Unit,")
		assertContains(js, "footer: (() -> (() -> Unit)?)? = null,")
		assertContains(js, "row({ index }, { mapOf(item to index, \"a,b\" to 0) })")
		assertContains(js, "val item by { __item().component2() }")
		assertContains(js, "footer?.invoke()")
	}

	@Test
	fun onlyWhatReadsSomethingIsALambda() {
		val jvm = compiled("<p id=\"a\">hi <b>there</b></p>\n<p title={a}>{a} and {b}</p>").jvm
		assertContains(jvm, "StaticHtml(\"<p id=\\\"a\\\">hi <b>there</b></p>\")")
		assertContains(jvm, "attrValue(\"title\") { a }")
		assertContains(jvm, "Text { \"\${textOf(a)} and \${textOf(b)}\" }")
	}

	@Test
	fun conditionsPickABranchAndNarrowTheNamesTheyCheck() {
		val js = compiled(
			"""
			<script kotlin>
				var user by state<String?>(null)
				var guest by state(false)
			</script>

			@if (user != null) {
				<p>{user.length}</p>
			} @else if (guest) {
				<p>guest</p>
			} @else {
				<p>nobody</p>
			}
			""",
		).js
		assertContains(js, "Choose({\n\t\tval user = user\n\t\tif (user != null) 0 else if (guest) 1 else 2\n\t}) { __branch ->")
		assertContains(js, "0 -> {\n\t\t\t\tval user by derived { user!! }")
		assertEquals(1, Regex("by derived").findAll(js).count())
	}

	@Test
	fun loopsReadTheirItemThroughAnAccessor() {
		val js = compiled("<script kotlin>\nvar items by state(listOf(1))\n</script>\n@for (item in items, key = item) { <p>{item}</p> }").js
		assertContains(js, "Each({ loopItems(items) }, { item -> item }) { __item ->")
		assertContains(js, "val item by __item")
	}

	@Test
	fun aLoopWithAnElseChoosesBetweenItsRowsAndTheEmptyContent() {
		val component = compiled(
			"""
			<script kotlin>
				var items by state(listOf(1))
			</script>

			@for (item in items, key = item) { <p>{item}</p> } @else { <p>none</p> }
			@for (item in items) { <p>{item}</p> } @else { <i>none</i> }
			""",
		)
		assertContains(component.js, "val __list0 by derived { loopItems(items) }\n\tChoose({ if (__list0.isEmpty()) 1 else 0 }) { __branch ->")
		assertContains(component.js, "if (__branch == 0) {\n\t\t\tEach({ __list0 }, { item -> item }) { __item ->")
		assertContains(component.js, "} else {\n\t\t\tStaticHtml(\"<p>none</p>\")")
		assertContains(component.js, "val __list1 by derived")
		assertContains(component.jvm, "val __list0 = loopItems(items)\n")
	}

	@Test
	fun keyBlocksRebuildOnTheirValue() {
		val js = compiled("<script kotlin>\nvar id by state(1)\n</script>\n@key (id) { <p>{id}</p> }\n@key (id\n+ 1) { <b></b> }").js
		assertContains(js, "Key({ id }) {\n\t\tElement(\"p\")")
		assertContains(js, "Key({ (id\n+ 1) }) {")
		assertContains(js, "import io.github.ayfri.lithe.Key\n")
	}

	@Test
	fun localValuesAreDerivedAndScopedToTheirBlock() {
		val js = compiled(
			"""
			<script kotlin>
				var items by state(listOf(1))
			</script>

			@for (item in items) {
				@val double: Int? = item * 2 // twice
				@if (double != null) { <p>{double}</p> }
			}
			""",
		).js
		assertContains(js, "val double: Int? by derived { item * 2 // twice\n }")
		assertContains(js, "val double by derived { double!! }")
	}

	@Test
	fun tagsNamingADeclarationCallItWithTheirAttributesInOrder() {
		val component = compiled(
			"""
			<script kotlin>
				prop val banner: @Markup (String) -> Unit
				prop val footer: String
				var on by state(false)

				fun first(label: () -> String) = Text(label)
				val view by derived { ::first }
			</script>

			<banner title="a" />
			<view label={"b"} />
			<first {on} @pick={n -> on = n}></first>
			<footer></footer>
			<table><tbody><first /></tbody></table>
			@for (row in listOf(view)) { <row /> }
			<row />
			@val local = view
			<local />
			<svg><view></view></svg>
			""",
		)
		val js = component.js
		assertContains(js, "Key({ banner }) {\n\t\tbanner(\n\t\t\t{ \"a\" },\n\t\t)\n\t}")
		assertContains(js, "Key({ view }) {\n\t\tview(\n\t\t\t{ \"b\" },\n\t\t)")
		assertContains(js, "\tfirst(\n\t\t{ on },\n\t\t{ { n ->\n")
		assertContains(js, "StaticHtml(\"<footer></footer>\")")
		assertContains(js, "Element(\"tbody\") {\n\t\t\tfirst()")
		assertContains(js, "Key({ row }) {\n\t\t\trow()")
		assertContains(js, "StaticHtml(\"<row></row>\")")
		assertContains(js, "Key({ local }) {")
		assertContains(js, "<svg><view></view></svg>")
	}

	@Test
	fun variableTagsRejectWhatACallCantTake() {
		val script = "<script kotlin>\nfun item() {}\n</script>\n"
		assertEquals(1, errors("$script<item>text</item>").size)
		for (attribute in listOf("{*a}", "@this={b}", "@@value={c}", "@style={d}")) assertEquals(1, errors("$script<item $attribute />").size, attribute)
		assertEquals(emptyList(), errors("$script<item> <!-- empty --> </item>"))
		assertEquals(1, errors("<script kotlin>\nimport web.storage.localStorage\nfun store() { localStorage.clear() }\n</script>\n<store />").size)
	}

	@Test
	fun theServerOutputDropsBrowserCodeAndWhatDependsOnIt() {
		val component = compiled(
			"""
			<script kotlin>
				import web.html.HTMLInputElement
				import web.storage.localStorage

				var input by ref<HTMLInputElement>()
				var draft by state("")
				fun save() = localStorage.setItem("d", draft)
				fun saveAll() = save()
				mount { saveAll() }
				effect(draft) { println(draft) }
			</script>

			<input @this={input} @@value={draft} @keydown={saveAll()}>
			""",
		)
		for (dropped in listOf("import web.", "ref<", "fun save", "mount", "effect", "onEvent", "thisRef", "keydown")) {
			assertFalse(dropped in component.jvm, dropped)
		}
		assertContains(component.jvm, "var draft by state(\"\")")
		assertContains(component.jvm, "attrValue(\"value\") { draft }")
		assertContains(component.js, "effect({ listOf<Any?>(draft) }) { println(draft) }")
		assertContains(component.js, "on(\"keydown\") {")
		assertContains(component.js, "thisRef<web.html.HTMLInputElement> { input = it }")
		assertContains(component.js, "bindValue({ draft }) { draft = it }")
	}

	@Test
	fun headRunsBeforeTheMarkupWithoutStyleScope() {
		val component = compiled("<B />\n@head {\n\t<title>x</title>\n\t<meta name=\"a\" content=\"b\">\n}\n<p>y</p>\n<style>* { color: red }</style>")
		val body = component.jvm.substringAfter("fun A() {")
		assertTrue(body.indexOf("Head {") < body.indexOf("B()"), body)
		assertContains(body, "Element(\"title\") {")
		assertContains(body, "attr(\"content\", \"b\")")
		assertFalse("StaticHtml(\"<meta" in body, body)
		val head = body.substringAfter("Head {").substringBefore("B()")
		assertFalse("l-" in head, head)
		assertContains(component.js, "import io.github.ayfri.lithe.Head")
	}

	@Test
	fun composeHtmlStaysOutOfTheServerOutput() {
		val component = compiled(
			"<script kotlin>\nimport org.jetbrains.compose.web.renderComposable\n</script>\n<div @this={ element -> renderComposable(element) {} }></div>",
		)
		assertContains(component.js, "import org.jetbrains.compose.web.renderComposable")
		assertFalse("renderComposable" in component.jvm)
		val adapter = compiled("<script kotlin>\nimport io.github.ayfri.lithe.compose.composeInto\n</script>\n<div @this={ e -> composeInto(e) {} }></div>")
		assertContains(adapter.js, "import io.github.ayfri.lithe.compose.composeInto")
		assertFalse("composeInto" in adapter.jvm)
	}

	@Test
	fun markupThatNeedsTheBrowserAtBuildTimeIsAnError() {
		val errors = errors("<script kotlin>\nimport web.window.window\nval width = window.innerWidth\n</script>\n<p>{width}</p>")
		assertEquals(listOf("src/A.lithe:5:5: this isn't possible during static rendering because it needs the browser API `window`, use it in `mount`, `effect` or an event handler"), errors)
		assertEquals(1, errors("<script kotlin>\nimport web.dom.Element\nprop val x: Element\n</script>").size)
		assertEquals(1, errors("<script kotlin>\nimport web.dom.*\n</script>").size)
		/** A loop variable shadows a browser name. */
		assertEquals(emptyList(), errors("<script kotlin>\nimport web.dom.document\nval all = listOf(1)\n</script>\n@for (document in all) { <p>{document}</p> }"))
	}

	@Test
	fun aPlainValThatReadsStateWarnsAndStillCompiles() {
		val result = compile(
			LitheSource(
				"src/A.lithe",
				"""
				<script kotlin>
					prop val label: String
					var count by state(0)
					fun describe() = "${'$'}label"
					val doubled = count * 2
					val title = describe()
					val total by derived { count + 1 }
					val read = { count }
					val constant = 3
				</script>
				<p>{doubled} {title} {total} {read()} {constant}</p>
				""".trimIndent(),
			),
		)
		assertEquals(
			listOf(
				"src/A.lithe:5:2: warning: `doubled` is computed once and doesn't follow `count`, write `val doubled by derived { ... }`",
				"src/A.lithe:6:2: warning: `title` is computed once and doesn't follow `describe`, write `val title by derived { ... }`",
			),
			result.diagnostics.map { it.toString() },
		)
		assertEquals(true, result.component != null)
	}

	@Test
	fun eventsAreTypedByEventAndElement() {
		val js = compiled("<input @input={e -> a = e.target.value}>\n<button @click={_ -> b()}>x</button>").js
		assertContains(js, "onEvent<web.input.InputEvent>(\"input\") { e ->")
		assertContains(js, "e as web.events.HasTargets<web.html.HTMLInputElement, web.html.HTMLInputElement>")
		assertContains(js, "onEvent<web.pointer.PointerEvent>(\"click\") { _ ->")
		assertFalse("_ as " in js)
	}

	@Test
	fun componentsGetPropsCallbacksAndChildren() {
		val component = compiled(
			"""
			<script kotlin>
				import web.window.window
			</script>

			<Item {id} label="a {b}" flag @@value={v} @select={e -> window.alert(e)}>
				@row { x -> <li>{x}</li> }
				loose
			</Item>
			<List> { (key, value) -> <li>{key}{value}</li> } </List>
			""",
		)
		for (expected in listOf(
			"id = { id },", "label = { \"a \${textOf(b)}\" },", "flag = { true },", "value = { v },", "onValueChange = { { v = it } },",
			"row = { { __x ->", "val x by __x", "children = { {", "children = { { __item ->", "val value by { __item().component2() }",
		)) {
			assertContains(component.js, expected)
		}
		assertContains(component.jvm, "select = { { e ->} },")
		assertContains(component.js, "window.alert(e)")
	}

	@Test
	fun spreadElementsMergeEveryAttributeIntoOneMap() {
		val jvm = compiled("<input type=\"a\" {*extra} aria-busy={busy} @style={color}>").jvm
		assertContains(
			jvm,
			"attributes {\n\t\t\tbuildMap {\n\t\t\t\tput(\"type\", \"a\")\n\t\t\t\tputAll(extra)\n\t\t\t\tput(\"aria-busy\", textOrNull(busy))\n" +
				"\t\t\t\tput(\"style\", joinStyles(this[\"style\"], styleEntry(\"color\", color)))\n\t\t\t}\n\t\t}",
		)
	}
}
