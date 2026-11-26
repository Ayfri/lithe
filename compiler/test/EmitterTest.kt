package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class EmitterTest {
	private fun compiled(text: String): CompiledComponent {
		val result = compile(LitheSource("src/ui/A.lithe", text.trimIndent()))
		assertEquals(emptyList(), result.diagnostics.map { it.toString() })
		return result.component!!
	}

	private fun errors(text: String) = compile(LitheSource("src/A.lithe", text.trimIndent())).diagnostics.map { it.toString() }

	@Test
	fun propsBecomeParametersAndBindablePropsAValueAndACallback() {
		val js = compiled(
			"""
			<script compose>
				prop val object: String
				prop var value: Int = 0 // note
				prop val select: (name: String) -> Any? = {}
			</script>
			""",
		).js
		assertContains(compiled("<script compose>\nprop val `in`: String\n</script>").js, "\t`in`: String,")
		assertEquals(1, errors("<script compose>\nprop val a-b: String\n</script>").size)
		assertEquals(1, errors("<script compose>\nprop val 1: String\n</script>").size)
		assertContains(js, "package ui\n")
		assertContains(js, "fun A(\n\t`object`: String,\n\tvalue: Int = 0 // note\n,\n\tonValueChange: (Int) -> Unit = {},\n\tselect: (name: String) -> Any? = {},\n) {")
		assertContains(js, "var value by bindable(value, onValueChange)")
	}

	@Test
	fun staticMarkupFoldsAndTextsMerge() {
		val jvm = compiled("<p id=\"a\">hi <b>there</b></p>\n<p>{a} and {b}</p>").jvm
		assertContains(jvm, "StaticHtml(\"<p id=\\\"a\\\">hi <b>there</b></p>\")")
		assertContains(jvm, "Text(\"\${textOf(a)} and \${textOf(b)}\")")
	}

	@Test
	fun theServerOutputDropsBrowserCodeAndWhatDependsOnIt() {
		val component = compiled(
			"""
			<script compose>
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
		assertContains(component.jvm, "attrValue(\"value\", draft)")
		assertContains(component.js, "on(\"keydown\") {")
		assertContains(component.js, "thisRef<web.html.HTMLInputElement> { input = it }")
		assertContains(component.js, "bindValue(draft) { draft = it }")
	}

	@Test
	fun markupThatNeedsTheBrowserAtBuildTimeIsAnError() {
		val errors = errors("<script compose>\nimport web.window.window\nval width = window.innerWidth\n</script>\n<p>{width}</p>")
		assertEquals(listOf("src/A.lithe:5:5: this isn't possible during static rendering because it needs the browser API `window`, use it in `mount`, `effect` or an event handler"), errors)
		assertEquals(1, errors("<script compose>\nimport web.dom.Element\nprop val x: Element\n</script>").size)
		assertEquals(1, errors("<script compose>\nimport web.dom.*\n</script>").size)
		/** A loop variable shadows a browser name. */
		assertEquals(emptyList(), errors("<script compose>\nimport web.dom.document\nval all = listOf(1)\n</script>\n@for (document in all) { <p>{document}</p> }"))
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
			<script compose>
				import web.window.window
			</script>

			<Item {id} label="a {b}" flag @@value={v} @select={e -> window.alert(e)}>
				@row { x -> <li>{x}</li> }
				loose
			</Item>
			""",
		)
		for (expected in listOf("id = id,", "label = \"a \${textOf(b)}\",", "flag = true,", "onValueChange = { v = it },", "row = { x ->", "children = {")) {
			assertContains(component.js, expected)
		}
		assertContains(component.jvm, "select = { e ->},")
		assertContains(component.js, "window.alert(e)")
	}

	@Test
	fun spreadElementsMergeEveryAttributeIntoOneMap() {
		val jvm = compiled("<input type=\"a\" {*extra} aria-busy={busy} @style={color}>").jvm
		assertContains(
			jvm,
			"attributes(buildMap {\n\t\t\tput(\"type\", \"a\")\n\t\t\tputAll(extra)\n\t\t\tput(\"aria-busy\", textOrNull(busy))\n\t\t\tput(\"style\", joinStyles(this[\"style\"], styleEntry(\"color\", color)))\n\t\t})",
		)
	}
}
