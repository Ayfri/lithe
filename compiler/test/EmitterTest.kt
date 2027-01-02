package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EmitterTest {
	/** The diagnostics but the ones about unused declarations, which the snippets here are full of, see [LintsTest]. */
	private val CompileResult.checked get() = diagnostics.filterNot { "never used" in it.message || "never assigned" in it.message }

	private fun compiled(text: String, options: CompileOptions = CompileOptions()): CompiledComponent {
		val result = compile(LitheSource("src/ui/A.lithe", text.trimIndent()), options)
		assertEquals(emptyList(), result.checked.map { it.toString() })
		return result.component!!
	}

	private fun errors(text: String) = compile(LitheSource("src/A.lithe", text.trimIndent())).checked.map { it.toString() }

	/** Each block reads its names from the Kotlin it holds, so the text of every block may hold what Kotlin would read as a char, a string or a comment. */
	@Test
	fun textOfBlocksIsNotReadAsKotlin() {
		val errors = errors(
			"""
			<script kotlin>
				suspend fun load() = 1
				val maybe: String? = null
				val items = listOf(1)
			</script>

			@await (val n = load()) {
				<p>{n}</p>
			} @pending {
				<p>Wait, it's coming</p>
			} @catch (error) {
				<p>It didn't load: {error.message}</p>
			}
			@if (val m = maybe) {
				<p>{m} isn't "empty, see https://a.b</p>
			} @else {
				<p>Nothing's here /* yet</p>
			}
			@when (maybe) {
				null -> { <p>Don't, see https://a.b</p> }
				else -> { <p>It's {maybe}</p> }
			}
			@for (item in items) {
				<p>Item's {item}</p>
			}
			@fun line(text: String) {
				<p>{text} won't break, see https://a.b</p>
			}
			@line("a")
			@try {
				<p>It's fine</p>
			} @catch { error ->
				<p>It isn't: {error.message}</p>
			}
			<a>How it's measured</a>
			""",
		)
		assertEquals(emptyList(), errors)
	}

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
		assertContains(js, "var value: Int by bindable(prop(value) { 0 }, onValueChange)")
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
			@footer()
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

	/** The server marks the picked option of a bound select, which it can't in a string written as it is. */
	@Test
	fun theServerBuildsTheOptionsOfTheMarkupOneByOne() {
		val component = compiled("<optgroup label=\"g\"><option>a</option></optgroup>\n<option value=\"b\">b</option>")
		assertFalse("StaticHtml" in component.jvm, component.jvm)
		assertContains(component.js, "StaticHtml(\"<optgroup label=\\\"g\\\"><option>a</option></optgroup>\")")
	}

	/** The lambda form is what repairs an id the browser doesn't draw like the server. */
	@Test
	fun aUniqueIdIsImportedWhereItIsUsedAndFollowedInItsAttribute() {
		val component = compiled("<script kotlin>\n\tval id = uniqueId()\n</script>\n<input id={id}>")
		val unused = compiled("<p>a</p>")
		for (code in listOf(component.jvm, component.js)) {
			assertContains(code, "import io.github.ayfri.lithe.uniqueId\n")
			assertContains(code, "attrValue(\"id\") { id }")
		}
		assertFalse("uniqueId" in unused.jvm || "uniqueId" in unused.js)
		assertContains(compiled("<script kotlin>\n\tprop val id: String = uniqueId()\n</script>\n<input id={id}>").js, "import io.github.ayfri.lithe.uniqueId\n")
	}

	/** Two imports of one name don't compile, the file's own wins. */
	@Test
	fun anAutomaticImportIsLeftOutWhenTheFileImportsThatName() {
		for (import in listOf("util.uniqueId", "util.newId as uniqueId")) {
			val component = compiled("<script kotlin>\n\timport $import\n\timport util.effect\n\tval id = uniqueId()\n\teffect { }\n</script>\n<input id={id}>")
			for (code in listOf(component.jvm, component.js)) {
				assertContains(code, "import $import\n")
				assertFalse("import io.github.ayfri.lithe.uniqueId\n" in code, code)
			}
			assertFalse("import io.github.ayfri.lithe.effect\n" in component.js, component.js)
		}
	}

	@Test
	fun listsJoinTheirEntriesAndQuotedValuesStayAsWritten() {
		val js = compiled(
			"<p class={\"btn\", variant, \"on\" on active} title=\"\$5 {price}\" data-x={mapOf<String, Int>()} rel={pair(a, b)}></p>\n" +
				"<B names={first, second} />",
		).js
		assertContains(js, "attr(\"class\") { spaced(\"btn\", variant, \"on\" on active) }")
		assertContains(js, "attr(\"title\") { \"\\\$5 \${textOf(price)}\" }")
		assertContains(js, "attr(\"data-x\") { textOrNull(mapOf<String, Int>()) }")
		assertContains(js, "attrValue(\"rel\") { pair(a, b) }")
		assertContains(js, "names = { spaced(first, second) },")
		assertContains(js, "import io.github.ayfri.lithe.on\n")
	}

	@Test
	fun styleListsDeclarationsAndTextStaysText() {
		val js = compiled("<p style={color, fontSize, \"a\" to b}></p>\n<i style={styles}></i>\n<b style=\"{css}\"></b>\n<u {style}></u>").js
		assertContains(js, "joinStyles(styleEntry(\"color\", color), styleEntry(\"font-size\", fontSize), styleEntry(\"a\" to b))")
		assertContains(js, "joinStyles(styleEntry(\"styles\", styles))")
		assertContains(js, "attr(\"style\") { \"\${textOf(css)}\" }")
		assertContains(js, "attrValue(\"style\") { style }")
	}

	@Test
	fun referencesBindStateVariablesAndStatePropertiesOnly() {
		val states = stateDeclarations(
			"var shared by state(0)\nvar chosen by derived { shared }\nval total by derived { shared }\n" +
				"object Settings { var volume by state(0)\n var title = \"\" }\nclass Form { var name by state(\"\") }",
		)
		assertEquals(setOf("shared", "chosen"), states.topLevel)
		val component = compiled(
			"""
			<script kotlin>
				prop var value: String = ""
				prop val form: Form
				var draft by state("")
				var picked: String by derived { draft }
				val local = Form()
				val typed: Form = make()
			</script>

			<input value={::value}>
			<input value={::draft}>
			<input value={::picked}>
			<input value={::chosen}>
			<input value={::shared}>
			<input value={Settings::volume}>
			<input value={form::name}>
			<input value={local::name}>
			<input value={typed::name}>
			@for (row: Form in rows) { <input value={row::name}> }
			<Slider value={::draft} volume={Settings::volume} sortBy={Form::name} onTitle={Settings::title} />
			""",
			CompileOptions(states = states),
		)
		for (target in listOf("value", "draft", "picked", "chosen", "shared", "Settings.volume", "form.name", "local.name", "typed.name", "row.name")) {
			assertContains(component.js, "bindValue({ $target }) { $target = it }")
		}
		for (expected in listOf(
			"value = { draft },", "onValueChange = { { draft = it } },", "volume = { Settings.volume },", "onVolumeChange = { { Settings.volume = it } },",
			"sortBy = { Form::name },", "onTitle = { Settings::title },",
		)) assertContains(component.js, expected)

		val rejected = "<script kotlin>\nobject S { var title = \"\" }\nval a = 1\nval g = make()\n</script>\n"
		for (reference in listOf("::a", "S::title", "g::name", "::missing")) {
			assertEquals(1, errors("$rejected<input value={$reference}>").size, reference)
		}
		/** A loop variable shadows the state of the same name. */
		assertEquals(1, errors("<script kotlin>\nvar x by state(0)\n</script>\n@for (x in xs) { <input value={::x}> }").size)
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
	fun whenBlocksPickABranchAndNarrowTheSubject() {
		val js = compiled(
			"""
			<script kotlin>
				var shape by state<Shape?>(null)
			</script>

			@when (shape) {
				null -> { <p>none</p> }
				is Circle if shape.radius > 1 -> { <p>{shape.radius}</p> }
				else -> { <p>{shape.name}</p> }
			}
			@when (val size = measure()) {
				is Big -> { <p>{size.weight}</p> }
			}
			@when {
				a > 1 -> { <b></b> }
				items.any { it -> it } -> { <i></i> }
			}
			""",
		).js
		assertContains(js, "Choose({\n\t\tval shape = shape\n\t\twhen (shape) {\n\t\t\tnull -> 0\n\t\t\tis Circle if shape.radius > 1 -> 1\n\t\t\telse -> 2")
		assertContains(js, "val shape by derived { shape as Circle }")
		assertContains(js, "val shape by derived { shape!! }")
		assertContains(js, "val __when0 by derived { measure() }\n\tChoose({\n\t\twhen (val size = __when0) {\n\t\t\tis Big -> 0\n\t\t\telse -> -1")
		assertContains(js, "val size by derived { __when0 as Big }")
		assertContains(js, "when {\n\t\t\ta > 1 -> 0\n\t\t\titems.any { it -> it } -> 1\n\t\t\telse -> -1")
	}

	@Test
	fun aDeclaredSubjectAndAValConditionRunTheirExpressionOnce() {
		val component = compiled(
			"@when (val size: Number = measure()) {\n\tis Int -> { <p>{size}</p> }\n\telse -> { <b>{size}</b> }\n}\n" +
				"@if (val found = search()) { <p>{found}</p> } @else if (val other: Any = fallback()) { <p>{other}</p> }",
		)
		for (code in listOf(component.js, component.jvm)) {
			for (call in listOf("measure()", "search()", "fallback()")) assertEquals(1, code.split(call).size - 1, "$call in $code")
			assertContains(code, "val size: Number by derived { __when0 }")
			assertContains(code, "val other: Any by derived { __if1!! }")
		}
		assertContains(component.jvm, "val __when0 by lazy { measure() }")
		assertContains(component.jvm, "val __if0 by lazy { search() }")
	}

	@Test
	fun aValConditionHoldsWhenItsValueIsNotNull() {
		val js = compiled(
			"""
			<script kotlin>
				prop val user: User
				var shape by state<Shape?>(null)
			</script>

			@if (val avatar = user.avatar) {
				<img src={avatar} alt="">
			} @else if (val circle: Circle = shape as? Circle) {
				<p>{circle.radius}</p>
			} @else {
				<p>none</p>
			}
			""",
		).js
		assertContains(js, "val __if0 by derived { user.avatar }\n\tval __if1 by derived { shape as? Circle }")
		assertContains(js, "if (__if0 != null) 0 else if (__if1 != null) 1 else 2")
		assertContains(js, "val avatar by derived { __if0!! }")
		assertContains(js, "val circle: Circle by derived { __if1!! }")
	}

	@Test
	fun localMarkupIsAFunctionOfAccessors() {
		val component = compiled(
			"""
			<script kotlin>
				prop val row: (@Markup () -> Unit)? = null
				var users by state(listOf("a"))
			</script>

			@fun row(user: String, big: Boolean = false) {
				<td>{user} {big}</td>
				@if (big) { @row(user) }
			}
			@for (user in users) {
				@row(user, big = true)
				<row {user} />
			}
			<Table row={::row} />
			""",
		)
		val js = component.js
		assertContains(js, "fun row(\n\t\tuser: () -> String,\n\t\tbig: () -> Boolean = { false },\n\t) {\n\t\tval user: String by user\n")
		assertContains(js, "row({ user })\n")
		assertContains(js, "row({ user }, big = { true })")
		assertContains(js, "\t\trow(\n\t\t\t{ user },\n\t\t)")
		assertContains(js, "row = { ::row },")
		assertFalse("row?.invoke" in js)
		assertEquals(1, errors("@fun x() { }\n<p>@x</p>").size)
		assertEquals(1, errors("@fun key() { }").size)
		assertEquals(1, errors("@fun x() { }\n@fun x() { }").size)
		assertEquals(1, errors("@if (a) { @fun x() { } }\n@x()").size)
	}

	@Test
	fun localMarkupGoesAboveTheFirstThingThatCanCallIt() {
		val js = compiled(
			"""
			@val limit = 3
			<p>@outer()</p>
			@fun outer() { @inner() }
			@fun inner() { <b>{limit}</b> }
			@fun alone() { <i></i> }
			<table>
				@fun cell() { <td></td> }
				<tr>@cell()</tr>
			</table>
			""",
		).js
		val order = listOf("fun alone()", "val limit by", "fun inner()", "fun outer()", "outer()\n").map { js.lastIndexOf(it) to it }
		assertEquals(order.map { it.second }, order.sortedBy { it.first }.map { it.second }, js)
		assertTrue(js.indexOf("fun cell()") < js.indexOf("Element(\"tbody\")"), js)
		assertEquals(1, errors("<p>@x()</p>\n@val a = 1\n@fun x() { {a} }").size, "rendered above what it reads")
		assertEquals(1, errors("@fun x() { @y() }\n@fun y() { @x() }").size, "mutual recursion")
		assertEquals(emptyList(), errors("@fun x(depth: Int) { @if (depth > 0) { @x(depth - 1) } }\n@x(2)"))
		/** A tag or an address with the name of a function doesn't call it. */
		assertEquals(emptyList(), errors("@fun label() { <b>{a}</b> a@b.com }\n@fun b() { <label>@label()</label> }"))
	}

	/** Only `@name { }` fills a prop, a `@fun` between the tags is local to the content like anywhere else. */
	@Test
	fun localMarkupBetweenTheTagsOfAComponentStaysInItsContent() {
		val js = compiled(
			"""
			<Card>
				@fun title(big: Boolean = false) { <b>{big}</b> }
				<p>@title()</p>
			</Card>
			""",
		).js
		assertContains(js, "Card(\n\t\tchildren = { {\n\t\t\tfun title(")
		assertFalse("title = {" in js)
		assertEquals(1, errors("<T>@row { a } loose @children { }</T>").size)
	}

	@Test
	fun awaitGivesTheLoaderAndABlockForEachOutcome() {
		val component = compiled(
			"""
			<script kotlin>
				var id by state(1)
			</script>

			@await (val user: User = load(id)) {
				<p>{user.name}</p>
			} @pending {
				<p>loading</p>
			} @catch (e) {
				<p>{e.message}</p>
			}
			@await (save()) { <b></b> }
			""",
		)
		/** The JVM code of a component that needs the browser sits in the frame of an island, one level deeper. */
		for ((code, tab) in listOf(component.js to "", component.jvm to "\t")) {
			fun expected(text: String) = text.replace("\n", "\n$tab")
			assertContains(code, expected("Await(\n\t\t{ load(id) },\n\t\tpending = {\n\t\t\tStaticHtml(\"<p>loading</p>\")\n\t\t},\n\t\tcatch = { __error ->\n\t\t\tval e by __error\n"))
			assertContains(code, expected("\t) { __value ->\n\t\tval user: User by __value\n"))
			assertContains(code, expected("Await(\n\t\t{ save() },\n\t) { __value ->\n\t\tStaticHtml(\"<b></b>\")"))
			assertContains(code, "import io.github.ayfri.lithe.Await\n")
		}
		val browser = errors("<script kotlin>\nimport web.window.window\n</script>\n@await (window.fetch(\"a\")) { x }")
		assertEquals(1, browser.size)
	}

	@Test
	fun tryGivesTheContentAndACatchWithTheErrorAndTheRetry() {
		val component = compiled("@try { <Risky /> } @catch { error, retry -> <p>{error.message}</p><button onclick { retry() }>again</button> }\n@try { <p>x</p> } @catch { <p>y</p> }")
		for (code in listOf(component.js, component.jvm)) {
			assertContains(code, "Try(\n")
			assertContains(code, ") { __error, __retry ->\n")
			assertContains(code, "val error by __error\n")
			assertContains(code, "val retry = __retry\n")
			assertContains(code, "import io.github.ayfri.lithe.Try\n")
		}
		/** A catch that names nothing declares nothing. */
		assertFalse("val  by" in component.js)
		val unnamed = compiled("@try { <p>x</p> } @catch { <p>y</p> }").js
		assertFalse("__error\n" in unnamed.substringAfter("{ __error, __retry ->"))
		/** Without a `@catch` the runtime's default shows nothing. */
		for (code in compiled("@try { <p>x</p> }").let { listOf(it.js, it.jvm) }) {
			assertContains(code, "Try(\n")
			assertFalse("__error" in code)
		}
		/** The error is read through its accessor, so a catch follows what it names like any other value. */
		assertContains(compiled("@try { <p>x</p> } @catch { error -> <p>{error.message}</p> }").js, "Text { textOf(error.message) }")
		assertEquals(emptyList(), errors("@try { <p>x</p> } @catch { error -> <p>{error.message}</p> }"))
		/** `@try` doesn't belong in a `<head>`, and takes no `<tr>` rows without a `<tbody>`. */
		assertEquals(1, errors("<head>@try { <title>a</title> } @catch { <title>b</title> }</head>").size)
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

				val first: @Markup (Boolean, (Boolean) -> Unit) -> Unit = { _, _ -> }
				// Picks what shows.
				val view: @Markup (String) -> Unit by derived { ::show }
			</script>

			<banner title="a" />
			<view label={"b"} />
			<first {on} onpick { on = it }></first>
			<footer></footer>
			<table><tbody><first /></tbody></table>
			@fun wrap(row: @Markup () -> Unit) { <row /> }
			<row />
			@val local: @Markup (String) -> Unit = view
			<local value={::on} />
			<svg><view></view></svg>
			""",
		)
		val js = component.js
		assertContains(js, "// Picks what shows.\n\tval view: (() -> String) -> Unit by derived { ::show }")
		assertContains(js, "val local: (() -> String) -> Unit by derived { view }")
		assertContains(js, "Key({ banner }) {\n\t\tbanner(\n\t\t\t{ \"a\" },\n\t\t)\n\t}")
		assertContains(js, "Key({ view }) {\n\t\tview(\n\t\t\t{ \"b\" },\n\t\t)")
		assertContains(js, "\tfirst(\n\t\t{ on },\n\t\t{ {\n\t\t\ton = it\n")
		assertContains(js, "StaticHtml(\"<footer></footer>\")")
		assertContains(js, "Element(\"tbody\") {\n\t\t\tfirst()")
		assertContains(js, "Key({ row }) {\n\t\t\trow()")
		assertContains(js, "StaticHtml(\"<row></row>\")")
		assertContains(js, "local(\n\t\t\t{ ::on },")
		assertContains(js, "<svg><view></view></svg>")
	}

	@Test
	fun aDynamicXlinkHrefIsWrittenAsHref() {
		val component = compiled("<script kotlin>\nprop val icon: String\n</script>\n<svg><use xlink:href={icon} /></svg>")
		for (code in listOf(component.js, component.jvm)) {
			assertContains(code, "attrValue(\"href\")")
			assertFalse("xlink:href" in code)
		}
	}

	@Test
	fun tagsOnlyRenderMarkup() {
		val script = "<script kotlin>\nimport ui.icon\nprop val title: String\nfun item() {}\nval view = ::item\n</script>\n"
		for (markup in listOf(
			"<icon />", "<title2 />@val title2 = 1\n<title2 />", "<item />", "<view />", "@for (row in rows) { <row /> }", "<C> { cell -> <cell /> } </C>",
			"@fun a(b: Int) { <b2 /> }@val b2 = 1\n<b2 />",
		)) assertTrue(errors(script + markup).any { "is rendered by a tag" in it }, markup)
	}

	@Test
	fun variableTagsRejectWhatACallCantTake() {
		val script = "<script kotlin>\nval item: @Markup () -> Unit = {}\n</script>\n"
		assertEquals(1, errors("$script<item>text</item>").size)
		for (attribute in listOf("{*a}", "@ref={b}", "@mount={c()}")) assertEquals(1, errors("$script<item $attribute />").size, attribute)
		assertEquals(emptyList(), errors("$script<item> <!-- empty --> </item>"))
		assertEquals(
			1,
			errors("<script kotlin>\nimport web.storage.localStorage\nval store: @Markup () -> Unit = { localStorage.clear() }\n</script>\n<store />").size,
		)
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
				effect { println(draft) }
				onDispose { println("gone") }
			</script>

			<input @ref={input} value={::draft} onkeydown { saveAll() }>
			<div @mount={ it.remove() }></div>
			""",
		)
		for (dropped in listOf("import web.", "ref<", "fun save", "mount", "effect", "onDispose {", "onEvent", "thisRef", "keydown", "setup")) {
			assertFalse(dropped in component.jvm, dropped)
		}
		assertContains(component.jvm, "var draft by state(\"\")")
		assertContains(component.jvm, "attrValue(\"value\") { draft }")
		assertContains(component.js, "effect { println(draft) }")
		assertContains(component.js, "on(\"keydown\") {")
		assertContains(component.js, "thisRef<web.html.HTMLInputElement>({ input }) { input = it }")
		assertContains(component.js, "bindValue({ draft }) { draft = it }")
		assertContains(component.js, "setup<web.html.HTMLDivElement> { it ->\n")
		assertContains(component.js, "import io.github.ayfri.lithe.effect\n")
		assertContains(component.js, "import io.github.ayfri.lithe.onDispose\n")
	}

	/** The binding listens first, so a handler of the same event reads the value it wrote. */
	@Test
	fun aBindingAndAHandlerOfItsEventShareAnElement() {
		val js = compiled(
			"""
			<script kotlin>
				var name by state("")
				var saved by state("")
			</script>

			<input value={::name} oninput { saved = name }>
			<p>{saved}</p>
			""",
		).js
		assertTrue(js.indexOf("bindValue({ name }) { name = it }") in 0..<js.indexOf("on(\"input\") {"), js)
	}

	@Test
	fun eachBindingHasItsRuntimeFunctionAndItsServerAttribute() {
		val component = compiled(
			"""
			<script kotlin>
				var plan by state("pro")
				var tags by state(listOf("a"))
				var city by state("lyon")
				var cities by state(listOf("lyon"))
				var price by state(1.5)
				var opened by state(false)
			</script>

			<input type="radio" value="pro" group={::plan}>
			<input type="checkbox" value={plan + "b"} group={::tags}>
			<input type="checkbox" value={"c"} group={::tags}>
			<select value={::city}></select>
			<select multiple value={::cities}></select>
			<input type="number" valueAsNumber={::price}>
			<details open={::opened}></details>
			""",
		)
		for (function in listOf(
			/** A group whose control has a value that can change reads it too, so it runs again with it. */
			"bindRadio({ plan }) { plan = it }", "bindCheckboxes({ textOf(plan + \"b\"); tags }) { tags = it }", "bindCheckboxes({ tags }) { tags = it }",
			"bindSelect({ city }) { city = it }", "bindSelectMany({ cities }) { cities = it }", "bindNumber({ price }) { price = it }",
			"bindOpen({ opened }) { opened = it }",
		)) assertContains(component.js, function)
		for (attribute in listOf(
			"attrValue(\"checked\") { plan == \"pro\" }", "attrValue(\"checked\") { textOf(plan + \"b\") in tags }", "attrValue(\"value\") { price }",
			"attrValue(\"open\") { opened }",
		)) assertContains(component.jvm, attribute)
		/** A select hands its value to the render, which marks its options, and a multiple one its values, each ended so no value differs from an empty one. */
		assertContains(component.jvm, "attrValue(\"lithe:value\") { city }")
		assertContains(component.jvm, "attrValue(\"lithe:values\") { cities.joinToString(\"\") { it + \"\\u001f\" } }")
	}

	@Test
	fun mountAndEffectInsideAStatementStayOutOfTheServerOutput() {
		val script = "<script kotlin>\nvar n by state(0)\nval stop = effect { println(n) }\nfun watch() { effect { println(n) } }\nif (n > 0) mount { println(n) }\n</script>\n"
		/** The plain `val` that reads state only warns. */
		fun errorsOf(markup: String) = compile(LitheSource("src/A.lithe", script + markup)).diagnostics.filterNot { it.warning }
		val component = compile(LitheSource("src/A.lithe", "$script<p>{n}</p>")).component!!
		for (dropped in listOf("effect", "mount", "fun watch", "val stop")) assertFalse(dropped in component.jvm, dropped)
		for (kept in listOf("val stop = effect { println(n) }", "fun watch() { effect { println(n) } }", "if (n > 0) mount { println(n) }")) {
			assertContains(component.js, kept)
		}
		assertEquals(emptyList(), errorsOf("<p>{n}</p>"))
		assertEquals(
			listOf("src/A.lithe:7:5: this isn't possible during static rendering because it needs the browser API `effect`, use it in `mount`, `effect` or an event handler"),
			errorsOf("<p>{stop}</p>").map { it.toString() },
		)
	}

	@Test
	fun aValAndAPropDefaultAreComputedOnceInStaticRendering() {
		val component = compiled("<script kotlin>\nprop val id: String = newId()\n</script>\n@val code = newCode()\n<label for={id}>{code}</label>")
		assertContains(component.jvm, "prop(id, lazy { newId() })")
		assertContains(component.jvm, "val code by lazy { newCode() }")
		assertContains(component.js, "prop(id) { newId() }")
		assertContains(component.js, "val code by derived { newCode() }")
	}

	@Test
	fun aFunParameterDefaultOverSeveralLinesIsKeptWhole() {
		val component = compiled("<script kotlin>\nval done = 5\nval skipped = 2\n</script>\n@fun row(n: Int = done\n\t- skipped) { <p>{n}</p> }\n@row()")
		assertContains(component.js, "n: () -> Int = { (done\n\t- skipped) },")
		assertContains(component.jvm, "n: () -> Int = { (done\n\t- skipped) },")
	}

	@Test
	fun aNameThatIsNotTheRuntimeFunctionKeepsItsStatement() {
		val component = compile(
			LitheSource(
				"src/A.lithe",
				"<script kotlin>\nprop val mount: Boolean\nval effect = 1\nval m = config.mount\nval next = effect + 1\nval shown = mount\n</script>\n<p>{m}{next}{shown}</p>",
			),
		).component!!
		for (kept in listOf("val effect = 1", "val m = config.mount", "val next = effect + 1", "val shown = mount")) assertContains(component.jvm, kept)
	}

	@Test
	fun headRunsBeforeTheMarkupWithoutStyleScope() {
		val component = compiled("<B />\n<head>\n\t<title>x</title>\n\t<meta name=\"a\" content=\"b\">\n</head>\n<p>y</p>\n<style>* { color: red }</style>")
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
			"<script kotlin>\nimport org.jetbrains.compose.web.renderComposable\n</script>\n<div @mount={ renderComposable(it) {} }></div>",
		)
		assertContains(component.js, "import org.jetbrains.compose.web.renderComposable")
		assertFalse("renderComposable" in component.jvm)
		val adapter = compiled("<script kotlin>\nimport io.github.ayfri.lithe.compose.composeInto\n</script>\n<div @mount={ composeInto(it) {} }></div>")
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
				"src/A.lithe:5:2: warning: `doubled` is computed once and doesn't follow `count`, write `val doubled by derived { ... }` [computed-once]",
				"src/A.lithe:6:2: warning: `title` is computed once and doesn't follow `describe`, write `val title by derived { ... }` [computed-once]",
			),
			result.checked.map { it.toString() },
		)
		assertEquals(true, result.component != null)
	}

	@Test
	fun anExpressionOfSeveralLinesStaysWhole() {
		val component = compiled(
			"<script kotlin>\n\tprop val done: Int\n\tprop val skipped: Int\n\tprop val items: List<Int>\n</script>\n@fun row(n: Int) { <i>{n}</i> }\n" +
				"<progress value={done\n\t- skipped}></progress>\n<B total={done\n\t- skipped} />\n@row(done\n\t- skipped)\n" +
				"@if (val left = done\n\t- skipped) { <p>{left}</p> }\n@for (n in items, key = n\n\t- 1) { <b>{n}</b> }",
		)
		for (expected in listOf(
			"attrValue(\"value\") { (done\n\t- skipped) }", "total = { (done\n\t- skipped) },", "row({ (done\n\t- skipped) })",
			"derived { (done\n\t- skipped) }", "{ n -> (n\n\t- 1) }",
		)) assertContains(component.js, expected)
		assertContains(component.jvm, "lazy { (done\n\t- skipped) }")
	}

	@Test
	fun aCommentOrAnnotationAboveAPlainValStillWarns() {
		val result = compile(
			LitheSource(
				"src/A.lithe",
				"""
				<script kotlin>
					prop val label: String
					var count by state(0)
					// twice
					val doubled = count * 2
					/** = label */
					fun describe() = "${'$'}label"
					val title = describe()
				</script>
				<p>{doubled} {title}</p>
				""".trimIndent(),
			),
		)
		assertEquals(
			listOf(
				"src/A.lithe:4:2: warning: `doubled` is computed once and doesn't follow `count`, write `val doubled by derived { ... }` [computed-once]",
				"src/A.lithe:8:2: warning: `title` is computed once and doesn't follow `describe`, write `val title by derived { ... }` [computed-once]",
			),
			result.checked.map { it.toString() },
		)
	}

	@Test
	fun aCommentAboveADelegatedNameKeepsItsNarrowing() {
		val component = compiled(
			"<script kotlin>\n/** The picked {item}, null = none. */\nvar picked: String? by state(null)\n</script>\n@if (picked != null) { <p>{picked.length}</p> }",
		)
		assertContains(component.js, "val picked by derived { picked!! }")
	}

	@Test
	fun anEffectThatOnlyReadsAValueInACallbackWarns() {
		fun warnings(effect: String) = compile(
			LitheSource("src/A.lithe", "<script kotlin>\nvar query by state(\"\")\nvar count by state(0)\neffect {\n$effect\n}\n</script>"),
		).checked.map { it.message.substringBefore(" is only") }

		for (late in listOf(
			"setTimeout({ search(query) }, 200)", "setInterval({\n\tcount = count + 1\n\tlog(query)\n}, 10)", "val observer = ResizeObserver { _, _ -> log(query) }",
			"val later = { query }", "button.onclick = {\n\tif (a) {\n\t\tlog(query)\n\t}\n}",
		)) assertEquals(listOf("`query`"), warnings(late), late)

		for (followed in listOf(
			"log(query)", "val text = query\nsetTimeout({ search(text) }, 200)", "log(query)\nsetTimeout({ search(query) }, 200)",
			"items.forEach { log(query) }", "if (a) {\n\tlog(query)\n} else {\n\tlog(count)\n}", "when {\n\ta -> { log(query) }\n}",
			"setTimeout({ count++ }, 1)", "setTimeout({ query = \"\" }, 1)", "onDispose { log(query) }", "untracked { log(query) }",
			"for (item in items) {\n\tlog(query)\n}", "buildString { append(query) }", "with(builder) {\n\tappend(query)\n}",
		)) assertEquals(emptyList(), warnings(followed), followed)
	}

	@Test
	fun eventsAreTypedByEventAndElement() {
		val js = compiled(
			"<input oninput { e -> a = e.target.value }>\n<button onclick { _ -> b() }>x</button>\n<textarea oninput { a = it.target.value }></textarea>\n<i onclick { c() }></i>",
		).js
		assertContains(js, "onEvent<web.input.InputEvent>(\"input\") { e ->")
		assertContains(js, "e as web.events.HasTargets<web.html.HTMLInputElement, web.html.HTMLInputElement>")
		assertContains(js, "onEvent<web.pointer.PointerEvent>(\"click\") { _ ->")
		assertFalse("_ as " in js)
		assertContains(js, "onEvent<web.input.InputEvent>(\"input\") { it ->\n\t\t\tit as web.events.HasTargets<web.html.HTMLTextAreaElement, web.html.HTMLTextAreaElement>")
		assertContains(js, "on(\"click\") {\n\t\t\tc()")
	}

	@Test
	fun aHandlerWrittenAsAReferenceCallsTheFunction() {
		val item = componentIndex(listOf(LitheSource("src/ui/Item.lithe", "<script kotlin>\nprop val onSelect: (id: Int) -> Any? = {}\nprop val onMove: (Int, Int) -> Unit\n</script>")))
		val component = compiled(
			"<button onclick={::save}>x</button>\n<div onsl-change={ form::reset }></div>\n<Item onSelect={::pick} onMove { a, b -> move(a, b) } />",
			CompileOptions(components = item),
		)
		val button = "it as web.events.HasTargets<web.html.HTMLButtonElement, web.events.EventTarget>"
		assertContains(component.js, "onEvent<web.pointer.PointerEvent>(\"click\") { it ->\n\t\t\t$button\n\t\t\tsave(it)")
		val div = "it as web.events.HasTargets<web.html.HTMLDivElement, web.events.EventTarget>"
		assertContains(component.js, "addListener<web.events.CustomEvent<*>>(\"sl-change\") { it ->\n\t\t\t$div\n\t\t\tform.reset(it)")
		assertContains(component.js, "onSelect = { {\n\t\t\tpick(it)\n\t\t} },")
		assertContains(component.jvm, "onSelect = { {\n\t\t\t\tpick(it)\n\t\t\t} },")
		assertFalse("::" in component.js.substringAfter("fun A("))
		/** Only a function that takes one value can be called with `it`, any other is passed as it is, like the value of any prop. */
		val passed = compiled("<Item onMove={::move} onSelect={onSelect} />", CompileOptions(components = item))
		assertContains(passed.js, "onMove = { ::move },")
		assertContains(passed.js, "onSelect = { onSelect },")
	}

	@Test
	fun eventsWithoutAPropertyAreAddedAsListeners() {
		val component = compiled("<div onsl-change { log(it.detail) } onfocusout { leave() }></div>")
		assertContains(component.js, "import io.github.ayfri.lithe.addListener\n")
		assertContains(component.js, "addListener<web.events.CustomEvent<*>>(\"sl-change\") { it ->\n\t\t\tit as web.events.HasTargets<web.html.HTMLDivElement, web.events.EventTarget>")
		assertContains(component.js, "addListener<web.focus.FocusEvent>(\"focusout\") {\n\t\t\tleave()")
		assertFalse("addListener" in component.jvm)
		/** `it.detail` is a `JsAny`, which Kotlin marks experimental. */
		assertContains(component.js, "@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)\n")
		assertFalse("OptIn" in component.jvm)
	}

	/** `A(post = post, load = { find() })` in a route, while the components keep calling each other with accessors. */
	@Test
	fun theKotlinOfAServerGivesValues() {
		val text = """
			<script kotlin>
				prop val post: Post
				prop val load: suspend () -> List<Post>
				prop val step: Int = uniqueStep()
				prop val title: String? = null
				prop val label: String? = "none"
				prop val onPick: (Int) -> Unit = {}
				prop val children: @Markup () -> Unit
				prop var count: Int = 0
			</script>
			<p>{post} {step} {title} {label} {count}</p>
			<children />
			"""
		val jvm = compiled(text, CompileOptions(perRequest = true)).jvm
		assertContains(jvm, "import io.github.ayfri.lithe.ServerPage\n")
		assertContains(
			jvm,
			"""
			context(_: Ui)
			fun ServerPage.A(
				post: Post,
				load: suspend () -> List<Post>,
				step: Int? = null,
				title: String? = null,
				label: String? = "none",
				onPick: ((Int) -> Unit)? = null,
				children: () -> Unit,
				count: Int? = null,
			) = AOfValues(
				{ post },
				{ load },
				step?.let { { it } },
				title?.let { { it } },
				{ label },
				onPick?.let { { it } },
				{ children },
				count?.let { { it } },
			)
			""".trimIndent(),
		)
		assertContains(jvm, "private fun AOfValues(\n\tpost: () -> Post,")
		assertFalse("ServerPage" in compiled(text).jvm)
		assertFalse("ServerPage" in compiled("<p>x</p>", CompileOptions(perRequest = true)).jvm)
	}

	/** A Kobweb site also has a composable `Counter` with defaults only, so a call that names nothing would be ambiguous. */
	@Test
	fun aTagThatGivesNoPropNamesOneWithItsDefault() {
		val counter = LitheSource("src/ui/Counter.lithe", "<script kotlin>\nprop val attrs: String = \"\"\nprop val step: Int = 1\n</script>\n<p>{step}</p>")
		val badge = LitheSource("src/ui/Badge.lithe", "<p>Badge</p>")
		val options = CompileOptions(components = componentIndex(listOf(counter, badge)))
		val parent = compile(LitheSource("src/App.lithe", "<script kotlin>\nimport ui.*\n</script>\n<Counter />\n<Badge />\n<Counter step={2} />"), options)
		val js = parent.component!!.js
		assertContains(js, "Counter(step = null)")
		assertContains(js, "Badge()")
		assertContains(js, "step = { 2 },")
	}

	@Test
	fun aRestPropCanBeTheAttributesOfAnSvgElement() {
		val mark = LitheSource(
			"src/ui/Mark.lithe", "<script kotlin>\n*prop val attributes: Attributes<SVGRectElement>\n</script>\n<svg><rect {*attributes} class=\"mark\" /></svg>",
		)
		val options = CompileOptions(components = componentIndex(listOf(mark)))
		val child = compiled(mark.content, options)
		assertContains(child.js, "attributes: (() -> Attributes<web.svg.SVGRectElement>)? = null,")
		val parent = compile(
			LitheSource("src/App.lithe", "<script kotlin>\nimport ui.Mark\n</script>\n<svg><Mark fill=\"red\" stroke-width={2} onclick { hit() } /></svg>"), options,
		).component!!
		for (expected in listOf(
			"RestAttribute(\"fill\") { \"red\" },", "RestAttribute(\"stroke-width\") { attributeValue(2) },", "addListener<web.pointer.PointerEvent>(\"click\") {",
		)) {
			assertContains(parent.js, expected)
		}
		/** Any SVG element, and any attribute of it. */
		val any = LitheSource("src/ui/Any.lithe", "<script kotlin>\n*prop val attributes: Attributes<SVGElement>\n</script>\n<g {*attributes} />")
		assertContains(compiled(any.content, CompileOptions(components = componentIndex(listOf(any)))).js, "Attributes<web.svg.SVGElement>")
		assertEquals(emptyList(), errors("<script kotlin>\n*prop val attributes: Attributes<SVGRectElement>\n</script>\n<rect {*attributes} />"))
		assertEquals(1, errors("<script kotlin>\n*prop val attributes: Attributes<SVGRectElement>\n</script>\n<circle {*attributes} />").size)
	}

	@Test
	fun attributesWithoutAPropGoToTheRestPropOfTheComponent() {
		val button = LitheSource(
			"src/ui/Button.lithe",
			"<script kotlin>\nprop val label: String\n*prop val attributes: Attributes<HTMLButtonElement>\n</script>\n<button {*attributes}>{label}</button>",
		)
		val options = CompileOptions(components = componentIndex(listOf(button)))
		val child = compiled(button.content, options)
		for (expected in listOf(
			"attributes: (() -> Attributes<web.html.HTMLButtonElement>)? = null,", "prop(attributes) { Attributes() }", "putAll(attributes)",
			"attributes.listen(this)",
		)) assertContains(child.js, expected)
		assertContains(child.jvm, "attributes: (() -> Attributes<Nothing>)? = null,")
		assertFalse("listen" in child.jvm)
		/** What a parent gives is only data to the component, which needs no browser of its own. */
		assertFalse(child.client.own)

		fun parent(markup: String) = compile(LitheSource("src/App.lithe", "<script kotlin>\nimport ui.Button\n</script>\n$markup"), options)
		val given = parent("<Button label=\"a\" disabled class={\"b\", \"c\"} data-x={1} style={\"color\" to \"red\"} onclick { log(it.clientX) } />").component!!
		for (expected in listOf(
			"label = { \"a\" },", "RestAttribute(\"disabled\") { \"\" },", "RestAttribute(\"class\") { spaced(\"b\", \"c\") },",
			"RestAttribute(\"data-x\") { textOrNull(1) },", "RestAttribute(\"style\") { joinStyles(","addListener<web.pointer.PointerEvent>(\"click\") { it ->",
			"it as web.events.HasTargets<web.html.HTMLButtonElement, web.events.EventTarget>",
		)) assertContains(given.js, expected)
		assertFalse("addListener" in given.jvm)
		assertTrue(given.client.own)
		val plain = parent("<Button label=\"a\" title=\"t\" />").component!!.client
		assertEquals(setOf("ui.Button"), plain.uses)
		assertEquals(setOf("ui.Button"), plain.rich)
		assertFalse(plain.own)
		assertEquals("Button(\n", parent("<Button label=\"a\" />").component!!.js.substringAfter("fun App() {\n\t").substringBefore('\t'))
		assertFalse("Attributes(" in parent("<Button label=\"a\" />").component!!.js)

		for (invalid in listOf(
			"<Button label=\"a\" href=\"/\" />", "<Button label=\"a\" lable=\"b\" />", "<Button label=\"a\" attributes={x} title=\"t\" />",
			"<Button label=\"a\" {*x} />", "<Button label=\"a\" title=\"t\" title=\"u\" />",
		)) assertEquals(1, parent(invalid).diagnostics.size, "$invalid ${parent(invalid).diagnostics}")
	}

	@Test
	fun aRestPropIsTypedAndOnItsElement() {
		for (invalid in listOf(
			"*prop val a: Map<String, String>", "*prop val a: Attributes<Button>", "*prop var a: Attributes<HTMLElement>",
			"*prop val a: Attributes<HTMLElement> = Attributes()", "*prop val a: Attributes<HTMLElement>\n*prop val b: Attributes<HTMLElement>",
		)) assertEquals(1, errors("<script kotlin>\n$invalid\n</script>").size, invalid)
		val link = "<script kotlin>\n*prop val a: Attributes<HTMLAnchorElement>\n</script>\n"
		assertEquals(emptyList(), errors("$link<a {*a}></a>"))
		assertEquals(1, errors("$link<div {*a}></div>").size)
		assertEquals(emptyList(), errors("<script kotlin>\n*prop val a: Attributes<HTMLElement>\n</script>\n<div {*a}></div>"))
	}

	@Test
	fun aComposableTagComposesIntoAHostOfItsOwn() {
		val component = compiled(
			"""
			<script kotlin>
				import androidx.compose.runtime.Composable

				prop val outer: @Composable () -> Unit
				var count by state(0)
				val badge: @Composable (Int) -> Unit = { widgets.Badge(it) }
			</script>

			<badge {count} />
			<outer />
			""",
		)
		for (expected in listOf(
			"attr(\"style\", \"display:contents\")", "val __composable = io.github.ayfri.lithe.compose.composeState { badge }",
			"val __argument0 = io.github.ayfri.lithe.compose.composeState(", "__composable.value(__argument0.value)", "composeState { outer }",
		)) assertContains(component.js, expected)
		for (expected in listOf("val badge: Any? = null", "outer: () -> Any?", "attr(\"style\", \"display:contents\")")) {
			assertContains(component.jvm, expected)
		}
		for (dropped in listOf("composeInto", "widgets", "composeState")) assertFalse(dropped in component.jvm, dropped)
		assertTrue(component.client.own)

		for (invalid in listOf("<p><badge /></p>", "<table><tbody><badge /></tbody></table>")) assertEquals(
			1,
			errors("<script kotlin>\nval badge: @Composable () -> Unit = {}\n</script>\n$invalid").size,
			invalid,
		)
	}

	@Test
	fun pageListenersAreBrowserCode() {
		val component = compiled(
			"""
			<script kotlin>
				import web.dom.document
				import web.window.window

				window.onkeydown { log(it.key) }
				document.onvisibilitychange { log("hidden") }
				document.body.onmouseenter { log("in") }
			</script>

			<p>y</p>
			""",
		)
		assertContains(component.js, "import io.github.ayfri.lithe.dom.*")
		for (kept in listOf("window.onkeydown", "document.onvisibilitychange", "document.body.onmouseenter")) assertContains(component.js, kept)
		for (dropped in listOf("onkeydown", "onvisibilitychange", "onmouseenter", "lithe.dom")) assertFalse(dropped in component.jvm, dropped)
		assertTrue(component.client.own)
	}

	@Test
	fun theRouteOfThePageHasAStandInWhateverItsSource() {
		for (call in listOf("window.route()", "window.route(MySource)")) {
			val component = compiled("<script kotlin>\nimport web.window.window\nvar path by $call\n</script>\n<p>{path}</p>")
			assertContains(component.jvm, "var path by state(\"/\")")
			assertContains(component.js, "var path by $call")
			assertTrue(component.client.own)
		}
		/** Another value of the page takes no argument. */
		assertFalse("state(0)" in compiled("<script kotlin>\nimport web.window.window\nval width by window.innerWidth(1)\n</script>").jvm)
		val imported = compiled("<script kotlin>\nimport io.github.ayfri.lithe.dom.navigate\nimport io.github.ayfri.lithe.matchRoute\nmount { navigate(\"/\") }\n</script>")
		assertFalse("lithe.dom" in imported.jvm)
		assertContains(imported.jvm, "import io.github.ayfri.lithe.matchRoute")
	}

	@Test
	fun valuesKeptOutsideOfThePageStartFromTheirDefault() {
		val component = compiled(
			"""
			<script kotlin>
				import web.dom.document
				import web.storage.localStorage
				import web.window.window

				var search by window.query("q", "a, (b")
				var page: Int by window.query("page", default = 1) // the page
				var theme by document.cookie("theme", "dark", days = 30)
				/** Kept. */
				var open by localStorage.item("open", true)
				var board by localStorage.item<Board>("board", Board(listOf(1, 2)), { it.encode() }, ::decode)
			</script>
			<p>{search} {page} {theme} {open} {board}</p>
			""",
		)
		for (line in listOf(
			"var search by requestQuery(\"q\", \"a, (b\")", "var page: Int by requestQuery(\"page\", default = 1)",
			"var theme by requestCookie(\"theme\", \"dark\", days = 30)", "var open by state(true)", "var board by state<Board>(Board(listOf(1, 2)))",
			"import io.github.ayfri.lithe.requestQuery\n", "import io.github.ayfri.lithe.requestCookie\n", "import io.github.ayfri.lithe.state\n",
		)) assertContains(component.jvm, line)
		/** Reading a storage the browser refuses throws. */
		assertContains(component.js, "var open by safeStorage { localStorage }.item(\"open\", true)")
		assertContains(component.js, "var search by window.query(\"q\", \"a, (b\")")
		assertTrue(component.client.own)
		/** Without the import of the browser's, it is a name of the file. */
		assertFalse("state(" in compiled("<script kotlin>\nval localStorage = Mine()\nvar a by localStorage.item(\"a\", 1)\n</script>").jvm)
	}

	@Test
	fun staticRenderingHoldsAStandInForThePageValues() {
		val component = compiled(
			"""
			<script kotlin>
				import web.dom.document
				import web.window.window

				val width by window.innerWidth()
				var y: Double by window.scrollY() // the position
				private val hidden by document.hidden()
				val tall by document . body . clientHeight()
				val label by derived { "${'$'}width ${'$'}y" }
			</script>

			<input value={::y} type="number">
			<p>{label} {hidden} {tall}</p>
			""",
		)
		for (expected in listOf(
			"val width by state(0)", "var y: Double by state(0.0)", "private val hidden by state(false)", "val tall by state(0)", "val label by derived",
		)) assertContains(component.jvm, expected)
		for (dropped in listOf("window", "document")) assertFalse(dropped in component.jvm, dropped)
		assertContains(component.js, "val width by window.innerWidth()")
		assertTrue(component.client.own)
	}

	@Test
	fun elementValuesOfThePageAreBrowserCode() {
		val errors = errors("<script kotlin>\nimport web.dom.document\nval focused by document.activeElement()\n</script>\n<p>{focused == null}</p>")
		assertEquals(1, errors.size, "$errors")
		assertContains(errors.single(), "the browser API `document`")
		/** A `window` of the file's own gets no stand-in. */
		val own = compiled("<script kotlin>\nval window = Frame()\nval width by window.innerWidth()\n</script>\n<p>{width}</p>")
		assertContains(own.jvm, "val width by window.innerWidth()")
	}

	/** A browser ends the element at `</script` followed by whitespace, `/` or `>` only. */
	@Test
	fun rawTextCanNameATagThatStartsLikeItsOwn() {
		val markup = "<div><script>let tags = \"</scripts>\"</script></div>"
		assertContains(compiled(markup).jvm, "<script>let tags = \\\"</scripts>\\\"</script>")
		assertTrue(errors("<script>\"</script/\"</script>").isNotEmpty())
	}

	@Test
	fun aChildrenPropCantBeNamedLikeABlock() {
		for (name in listOf("key", "html", "raw")) {
			assertContains(errors("<script kotlin>\nprop val $name: @Markup () -> Unit\n</script>").single(), "`@$name` is a block")
		}
	}

	@Test
	fun typeArgumentsStayInTheirArgumentOfLocalMarkup() {
		val js = compiled("@fun row(map: Map<String, Int>) { <b>{map}</b> }\n@row(mapOf<String, Int>())").js
		assertContains(js, "row({ mapOf<String, Int>() })")
	}

	@Test
	fun commentsCanBeLeftOutOfThePage() {
		val markup = "<!-- top -->\n<div>a <!-- inside --> b</div>\n<C><!-- content --></C>\n@if (x) { <!-- branch --><i></i> }"
		assertContains(compiled(markup).jvm, "<!--")
		val stripped = compiled(markup, CompileOptions(comments = false))
		for (output in listOf(stripped.js, stripped.jvm)) {
			assertFalse("Comment" in output || "<!--" in output, output)
			assertContains(output, "<div>a b</div>")
		}
	}

	@Test
	fun dynamicTagsRebuildTheirElementWhenTheNameChanges() {
		val component = compiled(
			"""
			<script kotlin>
				prop val level: Int
			</script>

			<{"h${'$'}level"} class="title" onclick { pick() }>Level {level}</>
			<{kind} />

			<style>h2 { color: red; }</style>
			""",
		)
		assertContains(component.js, "val __tag0 by derived { tagName(\"h\$level\") }\n\tKey({ __tag0 }) {\n\t\tElement(__tag0, {")
		assertContains(component.js, "on(\"click\") {")
		assertContains(component.jvm, "val __tag0 by lazy { tagName(\"h\$level\") }")
		assertContains(component.jvm, "val __tag1 by lazy { tagName(kind) }")
		assertTrue("l-" in component.jvm.substringAfter("Element(__tag0"), "a type selector can match any name")
		assertTrue(component.client.own)
	}

	@Test
	fun dynamicTagsNeedANameAndTheirEnd() {
		assertEquals(listOf("src/A.lithe:1:1: `<{...}>` is never closed"), errors("<{x}>text"))
		assertEquals(1, errors("<{}></>").size)
		assertEquals(1, errors("<div></></div>").size)
		assertEquals(1, errors("<table><{x}></></table>").size)
	}

	@Test
	fun aTextThatOnlyReadsTheKeyOfARowIsWrittenOnce() {
		val component = compiled(
			"""
			<script kotlin>
				var rows by state(listOf<Row>())
				var offset by state(0)
			</script>

			@for (row in rows, key = row.id) {
				<li data-id={row.id}>{row.id} {row.label}</li>
				<li>#{row.id}</li>
				<li>{row.id + offset} {row.id.toString()}</li>
				<b>{row.id.hashCode()}</b>
				@val row = rows.first()
				<li>{row.id}</li>
			}
			@for (row in rows, key = row.id + offset) { <p>{row.id}</p> }
			@for (row in rows) { <p>{row.id}</p> }
			""",
		)
		val js = component.js
		/** Hydration only repairs the attributes it follows. */
		assertContains(js, "attr(\"data-id\") { textOrNull(row.id) }")
		assertContains(js, "Text { \"\${textOf(row.id)} \${textOf(row.label)}\" }")
		assertContains(js, "Text(\"#\${textOf(row.id)}\")")
		assertContains(js, "Text { \"\${textOf(row.id + offset)} \${textOf(row.id.toString())}\" }")
		assertContains(js, "Text { textOf(row.id.hashCode()) }")
		/** The same read after a `@val` of the name, a key that isn't a member of the item and no key. */
		assertEquals(3, Regex("Text \\{ textOf\\(row\\.id\\) \\}").findAll(js).count())
	}

	@Test
	fun aComparisonWithTheRowKeyGoesThroughTheSelectorOfTheLoop() {
		val component = compiled(
			"""
			<script kotlin>
				var rows by state(listOf<Row>())
				var selected by state(0)
				var other by state(0)
				fun pick(id: Int) {}
			</script>

			@for (row in rows, key = row.id) {
				<tr class={"row", "danger" on (selected == row.id)} aria-current={row.id == selected && other > 0} onclick { if (selected == row.id) pick(row.id) }>
					<td data-a={other + selected == row.id} data-b={listOf(1).any { selected -> selected == row.id }}>{selected == row.id}</td>
					<td>{"(selected == row.id)"}</td>
				</tr>
				@val other = row.id
				<tr title={other == row.id}></tr>
			}
			""",
		)
		val js = component.js
		assertContains(js, "\tval __selector0 = keySelector { selected }\n\t")
		/** `other` is only compared after a `@val` declares it again, so it gets no selector. */
		assertEquals(1, Regex("keySelector \\{").findAll(js).count())
		assertContains(js, "\"danger\" on (__selector0(row.id))")
		assertContains(js, "__selector0(row.id) && other > 0")
		assertContains(js, "Text { textOf(__selector0(row.id)) }")
		/** Text, an event handler, which runs before the selector follows a write, a part of an operand, and names declared again. */
		for (kept in listOf(
			"\"(selected == row.id)\"", "if (selected == row.id) pick(row.id)", "other + selected == row.id", "selected -> selected == row.id",
			"other == row.id",
		)) {
			assertContains(js, kept)
		}
		assertFalse("keySelector" in component.jvm)
		assertContains(component.jvm, "\"danger\" on (selected == row.id)")
	}

	@Test
	fun aRowOfElementsAndTextsIsClonedFromATemplate() {
		val component = compiled(
			"""
			<script kotlin>
				var rows by state(listOf<Row>())
			</script>

			@for (row in rows, key = row.id) {
				<li class="item" data-id={row.id} ondblclick { rows = rows - row }><b title="b">{row.label} left</b> and <i class={"a", row.label}>x</i></li>
			}
			@for (row in rows) { <li><b><Item /></b></li> }
			@for (row in rows) { <li><b>static</b></li> }
			@for (row in rows) { <li>{row.label}</li> }

			<head>
				@for (row in rows) { <meta property="x" content={row.label}> }
			</head>

			<style>.item { color: red }</style>
			""",
		)
		val scope = scopeClass("/src/ui/A.lithe")
		assertContains(component.js, "ClonedElement(\"<li class=\\\"item $scope\\\"><b title=\\\"b\\\">\\n</b> and <i>x</i></li>\") {")
		assertContains(
			component.js,
			"bindings {\n\t\t\t\tattr(\"data-id\") { textOrNull(row.id) }\n\t\t\t\ton(\"dblclick\") {\n\t\t\t\t\trows = rows - row\n\t\t\t\t}\n\t\t\t}\n" +
				"\t\t\tchildAt(0) {\n\t\t\t\ttextAt(0) { \"\${textOf(row.label)} left\" }\n\t\t\t}\n\t\t\tchildAt(2) {\n\t\t\t\tbindings {",
		)
		/** A component builds its own nodes, a static row is already one chunk of HTML, and a lone element, in a head too, gains nothing. */
		assertEquals(1, Regex("ClonedElement\\(\"").findAll(component.js).count())
		assertFalse("ClonedElement" in component.jvm)
	}

	@Test
	fun editsOfTheMarkupTextsAloneLeaveADevelopmentBuildsKotlinAsItWas() {
		fun page(word: String, kind: String) = compiled(
			"""
			<script kotlin>
				var rows by state(listOf<Row>())
			</script>

			<!-- $word -->
			<Card title="$word" />
			<p class="$kind" title="$word {rows.size}">$word {rows.size} $word</p>
			<section><h2>$word</h2></section>
			@for (row in rows) { <li><b data-kind="$kind">$word</b>{row.label}</li> }
			""",
			CompileOptions(module = "app", devLiterals = true),
		)
		val first = page("one", "a")
		val second = page("two", "b")
		assertEquals(first.js, second.js)
		assertEquals(first.jvm, second.jvm)
		assertContains(first.js, "val __literals = devLiterals(\"app/src/ui/A.lithe\")")
		assertEquals("app/src/ui/A.lithe", first.literals!!.component)
		for (table in listOf(second.literals!!.js, second.literals.jvm)) {
			assertContains(table, " two ")
			assertContains(table, "two")
			assertContains(table, "<section><h2>two</h2></section>")
			assertFalse(table.any { "one" in it })
		}
		/** The browser clones the row from its template, which holds what never changes in it. */
		assertContains(second.literals.js, "<li><b data-kind=\"b\">two</b>\n</li>")
		assertFalse("__literals" in compiled("<p>one</p>").js)
	}

	@Test
	fun componentsGetPropsCallbacksAndChildren() {
		val component = compiled(
			"""
			<script kotlin>
				import web.window.window
				var v by state(0)
			</script>

			<Item {id} label="a {b}" flag value={::v} onSelect { window.alert(it) }>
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
		assertContains(component.jvm, "onSelect = { {} },")
		assertContains(component.js, "window.alert(it)")
	}

	@Test
	fun spreadElementsMergeEveryAttributeIntoOneCall() {
		val jvm = compiled("<input type=\"a\" {*extra} aria-busy={busy} style={color}>").jvm
		assertContains(
			jvm,
			"attributes {\n\t\t\tput(\"type\", \"a\")\n\t\t\tputAll(extra)\n\t\t\tput(\"aria-busy\", textOrNull(busy))\n" +
				"\t\t\tput(\"style\", joinStyles(this[\"style\"], styleEntry(\"color\", color)))\n\t\t}",
		)
	}

	/** A parameter is an accessor, which a default that reads it would otherwise print or pass on as it is. */
	@Test
	fun aDefaultOfLocalMarkupReadsTheValueOfAnEarlierParameter() {
		val component = compiled("@fun row(size: Int, label: String = \"\$size\", twice: Int = size * 2) { <b>{label} {twice}</b> }\n@row(1)")
		for (output in listOf(component.js, component.jvm)) {
			assertContains(output, "label: () -> String = { val size = size(); \"\$size\" },")
			assertContains(output, "twice: () -> Int = { val size = size(); size * 2 },")
		}
	}

	@Test
	fun aPropDefaultReadsOnlyThePropsBeforeIt() {
		fun script(props: String) = errors("<script kotlin>\n$props\n</script>")
		assertEquals(emptyList(), script("prop val size: Int = 1\nprop val label: String = \"\$size\""))
		for (props in listOf("prop val label: String = \"\$size\"\nprop val size: Int = 1", "prop val label: String = label + 1")) {
			assertContains(script(props).single(), "a default reads the props declared before its own")
		}
		/** A named argument, a lambda parameter and a member of the same name read no prop. */
		val others = "prop val label: String = items.map { size -> size }.joinToString(separator = \"\").take(a.size)\n"
		assertEquals(emptyList(), script("${others}prop val size: Int = 1\nprop val separator: String = \"\""))
	}

	/** An empty value and a missing attribute mean something else than `false` for these: `draggable=""` is not draggable. */
	@Test
	fun booleanStatesAreWrittenAsTrueAndFalse() {
		val component = compiled("<div draggable={a} spellcheck={false} contenteditable={b} writingsuggestions={c} hidden={d}></div>")
		for (output in listOf(component.js, component.jvm)) {
			for (name in listOf("draggable", "contenteditable", "writingsuggestions")) assertContains(output, "attr(\"$name\") { textOrNull(")
			assertContains(output, "attr(\"spellcheck\", textOrNull(false))")
			assertContains(output, "attrValue(\"hidden\") { d }")
		}
		assertContains(compiled("<div {*x} draggable={a}></div>").js, "put(\"draggable\", textOrNull(a))")

		val box = LitheSource("src/ui/Box.lithe", "<script kotlin>\n*prop val attributes: Attributes<HTMLElement>\n</script>\n<div {*attributes}></div>")
		val parent = compiled("<script kotlin>\nimport ui.Box\n</script>\n<Box draggable={a} />", CompileOptions(components = componentIndex(listOf(box))))
		assertContains(parent.js, "RestAttribute(\"draggable\") { textOrNull(a) },")
	}

	/** The lambda that writes a target would hide a variable called `it`, which the target reads. */
	@Test
	fun aBindingOfAVariableCalledItWritesIntoIt() {
		val component = compiled(
			"@for (it: Form in rows) { <input value={it::name}><p @ref={it.node}></p><Slider value={it::name} /> }",
			CompileOptions(states = stateDeclarations("class Form { var name by state(\"\") }")),
		)
		for (expected in listOf(
			"bindValue({ it.name }) { __bound -> it.name = __bound }", "({ it.node }) { __bound -> it.node = __bound }",
			"onValueChange = { { __bound -> it.name = __bound } },",
		)) assertContains(component.js, expected)
	}

	@Test
	fun spreadOfMapOfPutsItsPairsWithoutBuildingTheMap() {
		val component = compiled("<p {*mapOf(\"data-n\" to \"\${f(1, 2)}\", \"hidden\" to null)} {*mapOf(\"a\" to \"b\").plus(extra)}></p>")
		assertContains(component.js, "putAll(\"data-n\" to \"\${f(1, 2)}\", \"hidden\" to null)")
		assertContains(component.js, "putAll(mapOf(\"a\" to \"b\").plus(extra))")
	}
}
