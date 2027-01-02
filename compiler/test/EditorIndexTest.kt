package io.github.ayfri.lithe.compiler

import io.github.ayfri.lithe.compiler.editor.Component
import io.github.ayfri.lithe.compiler.editor.EditorFile
import io.github.ayfri.lithe.compiler.editor.FileIndex
import io.github.ayfri.lithe.compiler.editor.Form
import io.github.ayfri.lithe.compiler.editor.Project
import io.github.ayfri.lithe.compiler.editor.TokenType
import io.github.ayfri.lithe.compiler.editor.index
import kotlin.test.Test
import kotlin.test.assertEquals

class EditorIndexTest {
	private fun file(path: String, text: String) = EditorFile(path, LitheSource(path, text.trimIndent()))

	private fun indexOf(text: String, vararg others: EditorFile): FileIndex {
		val app = file("src/App.lithe", text)
		val components = others.filter { it.key.endsWith(".lithe") }.map(::Component) + Component(app)
		return index(app, Project(components, others.filter { it.key.endsWith(".kt") }))
	}

	/** Each use as `line name -> line of its declaration`, with the file when it is another one. */
	private fun FileIndex.uses(vararg others: EditorFile): List<String> {
		val project = Project(others.filter { it.key.endsWith(".lithe") }.map(::Component), others.filter { it.key.endsWith(".kt") })
		return occurrences.filter { it.form != Form.Declaration }.map { occurrence ->
			val declaration = declarations[occurrence.symbol] ?: project.declaration(occurrence.symbol)
			val target = declaration?.let {
				val line = it.file.source.position(it.name.start).line
				if (it.file.key == file.key) "$line" else "${it.file.key}:$line"
			}
			val written = if (occurrence.write) " =" else ""
			"${file.source.position(occurrence.span.start).line} ${file.content.substring(occurrence.span.start, occurrence.span.end)}$written -> $target"
		}
	}

	@Test
	fun theScriptAndTheMarkupShareTheDeclarationsOfTheComponent() {
		val found = indexOf(
			"""
			<script kotlin>
				prop val start: Int = 0
				var count by state(start)
				val doubled by derived { count * 2 }
				fun reset() { count = start }
			</script>

			<button onclick { reset() }>{count} ${'$'}{doubled}</button>
			<p title="{doubled} of {start}" onclick { count++ }></p>
			""",
		)
		assertEquals(
			listOf(
				"3 start -> 2", "4 count -> 3", "5 count = -> 3", "5 start -> 2", "8 reset -> 5", "8 count -> 3", "8 doubled -> 4", "9 doubled -> 4",
				"9 start -> 2", "9 count = -> 3",
			),
			found.uses(),
		)
	}

	@Test
	fun theInnermostDeclarationWins() {
		val found = indexOf(
			"""
			<script kotlin>
				val name = "a"
				val items = listOf(name)
				fun label(name: String) = "${'$'}name!"
				val lengths = items.map { name -> name.length }
				fun count(): Int {
					val items = items.size
					return items
				}
			</script>

			@for (name in items, key = name) {
				<p>{name} {label(name)}</p>
			} @else {
				{name}
			}
			@val items = name
			{items}
			""",
		)
		assertEquals(
			listOf(
				"3 name -> 2", "4 name -> 4", "5 items -> 3", "5 name -> 5", "7 items -> 3", "8 items -> 7", "12 items -> 3", "12 name -> 12",
				"13 name -> 12", "13 label -> 4", "13 name -> 12", "15 name -> 2", "17 name -> 2", "18 items -> 17",
			),
			found.uses(),
		)
	}

	@Test
	fun membersNamedArgumentsAndLabelsAreNoUse() {
		val found = indexOf(
			"""
			<script kotlin>
				val size = 1
				val box = Box(size = size)
				fun scale(factor: Int) = box.size * factor
				val big = scale(factor = box?.size ?: size)
				val map: (size: Int) -> String = { it.toString() }
				val reference = box::size
				val chosen = if (size > 0) ::scale else ::box
				val list = (0..size).map outer@{ return@outer it }
				val typed = when (val other = size) {
					1 -> other
					else -> try { other } catch (e: Exception) { e.hashCode() }
				}
			</script>
			""",
		)
		assertEquals(
			listOf(
				"3 size -> 2", "4 box -> 3", "4 factor -> 4", "5 scale -> 4", "5 factor -> 4", "5 box -> 3", "5 size -> 2", "7 box -> 3", "8 size -> 2",
				"8 scale -> 4", "8 box -> 3", "9 size -> 2", "10 size -> 2", "11 other -> 10", "12 other -> 10", "12 e -> 12",
			),
			found.uses().filterNot { it.contains(" Box ") },
		)
	}

	@Test
	fun aCallWithTypeArgumentsIsACallLikeAnyOther() {
		val found = indexOf(
			"""
			<script kotlin>
				fun load(key: String, retries: Int = 1) = key
				val first = load<Map<String, List<Int>>>("a", retries = 2)
				val second = listOf(1).map<Int, String> { it.toString() }
				val third = "x".let<String, Int>(String::length)
			</script>

			@await (val quote = load<Map<String, String>>("quote", retries = 3)) {
				{quote}
			}
			@if (first < second && third > (1)) {
				<p>{fetch<Int>(retries = 4)}</p>
			}
			""",
		)
		val functions = found.tokens.filter { it.type == TokenType.Function || it.type == TokenType.Method }
			.map { found.file.content.substring(it.span.start, it.span.end) }
		assertEquals(listOf("load", "load", "listOf", "map", "toString", "let", "load", "fetch"), functions)
		assertEquals(
			listOf("load", "listOf", "toString", "let", "load", "fetch"),
			found.calls.map { found.file.content.substring(it.name.start, it.name.end) },
		)
		assertEquals(
			listOf("3 load -> 2", "3 retries -> 2", "8 load -> 2", "8 retries -> 2", "9 quote -> 8"),
			found.uses().filter { it.substringAfter(' ').substringBefore(' ') in setOf("load", "retries", "quote") },
		)
	}

	@Test
	fun theKeyOfALoopIsColoredLikeANamedArgument() {
		val found = indexOf(
			"""
			<script kotlin>
				val items = listOf(1)
			</script>

			@for (item in items, key = item) {
				{item}
			}
			@if (val first = items.firstOrNull()) { {first} }
			""",
		)
		val equalsOfValue = found.tokens.filter { found.file.content.substring(it.span.start, it.span.end) == "=" }
			.count { found.file.source.position(it.span.start).line == found.file.content.lines().indexOfFirst { it.startsWith("@if") } + 1 }
		assertEquals(1, equalsOfValue)
		val line = found.file.content.lines().indexOfFirst { it.startsWith("@for") } + 1
		val colored = found.tokens.filter { found.file.source.position(it.span.start).line == line }.sortedBy { it.span.start }
			.map { found.file.content.substring(it.span.start, it.span.end) to it.type }
		assertEquals(
			listOf(
				"@for" to TokenType.Keyword, "item" to TokenType.Variable, "in" to TokenType.Keyword, "items" to TokenType.Variable, "key" to TokenType.Parameter,
				"=" to TokenType.Operator, "item" to TokenType.Variable, "{" to TokenType.Operator,
			),
			colored,
		)
	}

	@Test
	fun suspendIsAKeywordBeforeATypeAndALambdaToo() {
		val found = indexOf(
			"""
			<script kotlin>
				prop val load: suspend () -> String
				val again = suspend { load() }
				val loads = listOf<suspend () -> Unit>()
				fun run(block: suspend () -> Unit, wait: (suspend () -> Unit)? = null) = job.suspend(block)
				private suspend fun save() = load()
			</script>
			""",
		)
		val colors = found.tokens.filter { found.file.content.substring(it.span.start, it.span.end) == "suspend" }.sortedBy { it.span.start }.map { it.type }
		assertEquals(List(5) { TokenType.Keyword } + TokenType.Method + TokenType.Keyword, colors)
	}

	@Test
	fun aComparisonIsNoListOfTypeArguments() {
		val found = indexOf(
			"""
			<script kotlin>
				val a = 1
				val b = 2
				val c = 3
				val inside = if (a < b) c else if (c > (a)) b else 0
				val wide = a < b && c > (a)
			</script>
			""",
		)
		assertEquals(emptyList(), found.tokens.filter { it.type == TokenType.Function || it.type == TokenType.Method })
		assertEquals(emptyList(), found.calls)
	}

	@Test
	fun classesScopeTheirMembers() {
		val found = indexOf(
			"""
			<script kotlin>
				val label = "outer"
				class Item(val label: String) : Comparable<Item> {
					val shout = label.uppercase() + suffix
					val suffix = "!"
					override fun compareTo(other: Item) = label.compareTo(other.label)
				}
				enum class Tone { Info, Ok }
				val tone = Tone.Ok
				val item = Item(label)
			</script>
			""",
		)
		assertEquals(
			listOf("3 Item -> 3", "4 label -> 3", "4 suffix -> 5", "6 Item -> 3", "6 label -> 3", "6 other -> 6", "9 Tone -> 8", "10 Item -> 3", "10 label -> 2"),
			found.uses(),
		)
	}

	@Test
	fun blocksDeclareTheNamesOfTheirContent() {
		val found = indexOf(
			"""
			<script kotlin>
				var field by state<HTMLInputElement?>(null)
				var text by state("")
				suspend fun load() = text
			</script>

			@fun row(value: String, strong: Boolean = false) {
				<li>{value} {strong}</li>
			}

			<ul>@row(text, strong = true)</ul>
			@if (val found = text.ifEmpty { null }) { {found} }
			@await (val data = load()) { {data} } @catch (e) { {e} }
			<input value={::text} @ref={field} @mount={ node -> node.focus() } oninput { event -> text = event.type }>
			<div @mount={ it.focus() } {*mapOf("a" to text)} style={text} class={"x" on (text == "")}></div>
			""",
		)
		assertEquals(
			listOf(
				"4 text -> 3", "8 value -> 7", "8 strong -> 7", "11 row -> 7", "11 text -> 3", "11 strong -> 7", "12 text -> 3", "12 found -> 12",
				"13 load -> 4", "13 data -> 13", "13 e -> 13", "14 text = -> 3", "14 field = -> 2", "14 node -> 14", "14 text = -> 3", "14 event -> 14",
				"15 text -> 3", "15 text -> 3", "15 text -> 3",
			),
			found.uses(),
		)
	}

	@Test
	fun componentsTheirPropsAndAliasesAreFoundAcrossFiles() {
		val field = file(
			"src/ui/Field.lithe",
			"""
			<script kotlin>
				prop var value: String
				prop val label: String
				prop val hint: @Markup () -> Unit = {}
			</script>
			<label>{label}<input value={::value}>@hint()</label>
			""",
		)
		val model = file(
			"src/model/Names.kt",
			"""
			package model

			const val TITLE = "Name"
			fun shout(text: String) = text.uppercase()
			""",
		)
		val app = """
			<script kotlin>
				import ui.Field
				import ui.Field as Input
				import model.TITLE
				import model.*

				var value by state("")
				val label = TITLE
			</script>

			<Field {::value} {label} />
			<Field value={shout(value)} label="a" onValueChange { value = it }>
				@hint { <b></b> }
			</Field>
			<Input label={label} value={::value}></Input>
			"""
		val found = indexOf(app, field, model)
		val ui = "src/ui/Field.lithe"
		assertEquals(
			listOf(
				"2 Field -> $ui:1", "3 Field -> $ui:1", "4 TITLE -> src/model/Names.kt:3", "8 TITLE -> src/model/Names.kt:3",
				"11 Field -> $ui:1", "11 value = -> 7", "11 value -> $ui:2", "11 label -> 8", "11 label -> $ui:3",
				"12 Field -> $ui:1", "12 value -> $ui:2", "12 shout -> src/model/Names.kt:4", "12 value -> 7", "12 label -> $ui:3", "12 onValueChange -> $ui:2",
				"12 value = -> 7", "13 hint -> $ui:4", "14 Field -> $ui:1",
				"15 Input -> 3", "15 label -> $ui:3", "15 label -> 8", "15 value -> $ui:2", "15 value = -> 7", "15 Input -> 3",
			),
			found.uses(field, model),
		)
	}

	@Test
	fun theCodeOfStyleValuesReadsTheScript() {
		val found = indexOf(
			"""
			<script kotlin>
				val gap = 4
				var progress by state(.5)
			</script>

			<p class="bar">a</p>

			<style>
				.bar { width: ${'$'}{progress * 100}%; margin: url(a.png) ${'$'}{gap}px; }
				@media (width >= ${'$'}{gap}px) { .bar::after { content: "${'$'}gap"; } }
			</style>
			""",
		)
		assertEquals(listOf("6 bar -> 9", "9 progress -> 3", "9 gap -> 2", "10 gap -> 2", "10 bar -> 9", "10 gap -> 2"), found.uses())
	}

	@Test
	fun classesOfTheStyleBlocksAreTheOnesTheElementsHold() {
		val found = indexOf(
			"""
			<script kotlin>
				val tone = "ok"
			</script>

			<span class="badge strong other">a</span>
			<span class="badge {tone} strong">b</span>
			<span class={"badge", tone, "strong" on (tone == "badge")}>c</span>

			<style>
				.badge { padding: .5rem; & .strong:hover { color: red; } }
				/* .other */
			</style>
			""",
		)
		assertEquals(
			listOf(
				"5 badge -> 10", "5 strong -> 10", "6 badge -> 10", "6 tone -> 2", "6 strong -> 10", "7 badge -> 10", "7 tone -> 2", "7 strong -> 10", "7 tone -> 2",
			),
			found.uses(),
		)
	}

	@Test
	fun aStyleClassWithNonAsciiCharactersIsOneName() {
		val found = indexOf(
			"""
			<p class="carte-légende">a</p>

			<style>
				.carte-légende { color: red }
			</style>
			""",
		)
		assertEquals(listOf("1 carte-légende -> 4"), found.uses())
	}

	@Test
	fun everyNameOfAMarkupExpressionIsAToken() {
		val found = indexOf(
			"""
			<script kotlin>
				val box = Box()
				val label by state("")
			</script>

			<p title="{box.propriété}" onclick { box.run(label) }>{box.name} {box?.propriété.length}</p>
			@if (box.ready && box.propriété.isNotEmpty()) {
				{label.trim()}
			}
			@for (item in box.items, key = item.id) {
				<li>{item.titre}</li>
			}
			""",
		)
		val members = found.tokens.filter { it.type == TokenType.Property || it.type == TokenType.Method }
			.map { found.file.content.substring(it.span.start, it.span.end) }
		assertEquals(
			listOf("propriété", "run", "name", "propriété", "length", "ready", "propriété", "isNotEmpty", "trim", "items", "id", "titre"),
			members,
		)
	}
}
