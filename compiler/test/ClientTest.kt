package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClientTest {
	private val index = componentIndex(listOf("Card", "Badge", "ui/Row").map { LitheSource("src/$it.lithe", "") })

	private fun compiled(text: String, options: CompileOptions = CompileOptions(components = index)): CompiledComponent {
		val result = compile(LitheSource("src/A.lithe", text.trimIndent()), options)
		return checkNotNull(result.component) { result.diagnostics.joinToString("\n") }
	}

	@Test
	fun aComponentThatOnlyComputesItsMarkupNeedsNoBrowser() {
		val server = listOf(
			"<script kotlin>\nprop val title: String = \"none\"\nval upper = title.uppercase()\n</script>\n<h1>{upper}</h1>",
			"<script kotlin>\nprop val items: List<String>\n</script>\n@for (item in items) { <li>{item}</li> }",
			"<script kotlin>\nprop val flag: Boolean\n</script>\n@if (flag) { <p>on</p> } @else { <p>off</p> }",
			"<script kotlin>\nval count by state(0)\n</script>\n<p>{count}</p>",
			"<script kotlin>\nprop val title: String\n</script>\n<head><title>{title}</title></head>\n<Card title={title} />",
			"<p>a</p>\n<style>\n\tp { color: red; }\n</style>",
			"<script kotlin>\nval id = uniqueId()\n</script>\n<label for={id}>a</label>\n<input id={id}>",
		)
		for (text in server) {
			val client = compiled(text).client
			assertFalse(client.own, text)
			assertFalse(client.unknown, text)
			assertFalse(client.candidate, text)
		}
	}

	/** `Date`, `Promise` and the other globals of Kotlin/JS are names of the app too once something declares or imports them. */
	@Test
	fun aGlobalOfTheBrowserThatTheComponentImportsOrDeclaresIsItsOwn() {
		val server = listOf(
			"<script kotlin>\nimport shop.model.Date\n</script>\n<p>{Date(2024, 1, 1).label}</p>",
			"<script kotlin>\nprop val JSON: String\n</script>\n<p>{JSON}</p>",
			"<script kotlin>\nval console = listOf(\"a\")\n</script>\n<p>{console.size}</p>",
		)
		for (text in server) assertFalse(compiled(text).client.own, text)
		val global = compile(LitheSource("src/A.lithe", "<script kotlin>\nval now = Date.now()\n</script>\n<p>{now}</p>"), CompileOptions(components = index))
		assertContains(global.diagnostics.single().message, "the browser API `Date`")
	}

	/** A page keeps the styles of what it renders through tags, through its Kotlin and through the functions of `.kt` files, and of nothing else. */
	@Test
	fun aPageShowsTheComponentsItRendersDirectlyOrNot() {
		val app = compiled("<script kotlin>\nprop val footer: @Markup () -> Unit = { Badge() }\n</script>\n<Card />\n@footer()").client
		assertEquals(setOf("Card"), app.uses)
		assertEquals(setOf("Card", "Badge"), app.renders)
		val card = compiled("<script kotlin>\nimport ui.Row as Line\n</script>\n<p>{Line}</p>").client
		assertEquals(setOf("ui.Row"), card.renders)
		val unused = ClientUse(own = false, unknown = false, uses = emptySet(), rich = emptySet())
		val named = mapOf("App" to listOf(app), "Card" to listOf(card), "Badge" to listOf(unused), "ui.Row" to listOf(unused), "Tip" to listOf(unused))
		assertEquals(setOf("App", "Card", "Badge", "ui.Row"), renderedComponents(named, "App", emptySet()))
		assertEquals(setOf("App", "Card", "Badge", "ui.Row", "Tip"), renderedComponents(named, "App", setOf("Tip", "fun")))
		/** A KDoc example or a string names no component. */
		val names = kotlinNames("/** <Tip /> */\nfun Ui.footer() = ui.Row(label = \"Card \${Badge()}\")")
		assertTrue("Row" in names && "Badge" in names, "$names")
		assertFalse("Tip" in names || "Card" in names, "$names")
	}

	/** A folder named like a keyword is a package the entry points of a build still name. */
	@Test
	fun theNamesOfAComponentAreQualifiedWithoutKeywords() {
		val source = LitheSource("src/in/shop/Card.lithe", "")
		assertEquals("`in`.`shop`.CardStyles", qualifiedCode(source, "CardStyles"))
		assertEquals("Card", qualifiedCode(LitheSource("src/Card.lithe", ""), "Card"))
	}

	@Test
	fun whatReactsToTheBrowserIsClientCode() {
		val interactive = listOf(
			"<button onclick {}>x</button>",
			"<script kotlin>\nvar text by state(\"\")\n</script>\n<input value={::text}>",
			"<script kotlin>\nvar box: HTMLDivElement? = null\n</script>\n<div @ref={box}></div>",
			"<p @mount={ }>x</p>",
			"<script kotlin>\nmount { }\n</script>",
			"<script kotlin>\neffect { }\n</script>",
			"<script kotlin>\nimport web.window.window\nval width by window.innerWidth()\n</script>",
			"<script kotlin>\nimport web.dom.document\nval title = document.title\n</script>",
			"@await (load()) { <p>x</p> }",
			"<Card onSave {} />",
		)
		for (text in interactive) assertTrue(compiled(text).client.own, text)
		/** A server that renders each request just loaded the value, which a build may have loaded long ago. */
		assertFalse(compiled("@await (load()) { <p>x</p> }", CompileOptions(components = index, perRequest = true)).client.own)
	}

	@Test
	fun aStateOfAKotlinFileIsFollowedInTheBrowser() {
		val states = CompileOptions(components = index, states = stateDeclarations("var theme by state(\"light\")\nobject Cart { var count by state(0) }"))
		assertTrue(compiled("<p>{theme}</p>", states).client.own)
		assertTrue(compiled("<p>{Cart.count}</p>", states).client.own)
		assertFalse(compiled("<p>{themes}</p>", states).client.own)
	}

	/** Only the Kotlin of a component names a state: a word of its text, of its CSS or of a comment doesn't make it need the browser. */
	@Test
	fun aStateIsFollowedWhereTheCodeReadsItAndNowhereElse() {
		val states = CompileOptions(components = index, states = stateDeclarations("var theme by state(\"light\")\nobject Cart { var count by state(0) }"))
		val read = listOf(
			"<p class={theme}>x</p>",
			"<button onclick { Cart.count++ }>Add</button>",
			"<p title=\"Theme {theme}\">x</p>",
			"@if (Cart.count > 0) { <p>x</p> }",
			"<script kotlin>\n\tval upper by derived { theme.uppercase() }\n</script>\n<p>{upper}</p>",
			"<script kotlin>\n\tprop val shown: String = theme\n</script>\n<p>{shown}</p>",
			"<script kotlin>\n\timport demo.Cart as Basket\n</script>\n<p>{Basket.count}</p>",
			"<p>x</p>\n<style>p { color: \${theme} }</style>",
		)
		for (text in read) assertTrue(compiled(text, states).client.own, text)
		val named = listOf(
			"<h1>Cart</h1>\n<p>Pick a theme</p>",
			"<!-- the theme comes later -->\n<p>x</p>",
			"<p class=\"theme\">x</p>\n<style>.theme { color: red }</style>",
			"<script kotlin>\n\t/** Not the theme. */\n\tval label = \"theme\"\n</script>\n<p>{label}</p>",
		)
		for (text in named) assertFalse(compiled(text, states).client.own, text)
	}

	@Test
	fun aFunctionThatMentionsAStateInItsDocumentationDoesNotReadIt() {
		val states = stateDeclarations("var value by state(0)") +
			stateDeclarations("/** Gives the `value` or the `default`. */\nfun <T> pick(given: T?, default: T): T = given ?: default\nfun text() = \"value\"")
		assertEquals(emptySet(), states.readers)
	}

	@Test
	fun aFunctionThatReadsASharedStateMakesItsCallerFollowIt() {
		/** The state is in one file, the function that reads it in another, and a third function calls that one. */
		val states = stateDeclarations("var theme by state(\"light\")") + stateDeclarations("fun label() = theme.uppercase()\nfun pure(x: Int) = x + 1") +
			stateDeclarations("fun title() = label() + \"!\"\nobject Cart { var count by state(0) }\nprivate fun total() = Cart.count")
		assertEquals(setOf("label", "title", "total"), states.readers)
		val options = CompileOptions(components = index, states = states)
		for (call in listOf("label()", "title()", "total()")) assertTrue(compiled("<p>{$call}</p>", options).client.own, call)
		assertFalse(compiled("<p>{pure(1)}</p>", options).client.own)
	}

	@Test
	fun aNameThatIsNoComponentOfTheBuildMayHoldAnyState() {
		assertTrue(compiled("<Header />").client.unknown)
		assertTrue(compiled("<Card />", CompileOptions()).client.unknown)
		val known = compiled("<Card /><Badge />").client
		assertFalse(known.unknown)
		assertEquals(setOf("Card", "Badge"), known.uses)
		assertFalse(known.candidate)
	}

	@Test
	fun contentFunctionsAndRestAttributesCantBeWrittenInThePage() {
		assertEquals(emptySet(), compiled("<Card title=\"a\" count={1 + 1} />").client.rich)
		for (text in listOf("<Card>@row { item -> <p>{item}</p> }</Card>", "<Card onSave={ { } } />", "<Card onSave={::save} />")) {
			val client = compiled(text).client
			assertEquals(setOf("Card"), client.rich, text)
			assertTrue(client.candidate, text)
		}
		/** A variable can hold the function too, which only the type of the prop tells. */
		val typed = componentIndex(listOf(LitheSource("src/Card.lithe", "<script kotlin>\nprop val onSave: ((String) -> Unit)? = null\n</script>")))
		assertEquals(setOf("Card"), compiled("<Card onSave={log} />", CompileOptions(components = typed)).client.rich)
		assertEquals(emptySet(), compiled("<Card onSave={null} />", CompileOptions(components = typed)).client.rich)
		/** Markup without parameters can be HTML of the page, the build tells from the components it renders whether it is. */
		val slots = compiled("<Card>text <Badge /></Card>\n<Card>@main { <p>a</p> }</Card>\n<Badge>  </Badge>").client
		assertEquals(emptySet(), slots.rich)
		assertEquals(setOf("children", "main"), slots.slots.getValue("Card").props)
		assertEquals(setOf("Badge"), slots.slots.getValue("Card").inside)
		assertFalse("Badge" in slots.slots)
		assertTrue(slots.candidate)
		/** The attributes that no prop names go to the rest prop of the component. */
		val withRest = compiled("<Card class=\"x\" />", CompileOptions(components = index + ("Card" to componentProps()))).client
		assertEquals(setOf("Card"), withRest.rich)
	}

	@Test
	fun aComponentThatCanBeAnIslandMarksItsContentOnTheServer() {
		val component = compiled(
			"""
			<script kotlin>
				import model.Item
				prop val item: Item
				prop var count: Int = 0
				prop val onSave: () -> Unit
				*prop val attributes: Attributes<HTMLButtonElement>
			</script>
			<button {*attributes} onclick { count++ }>{item.name}</button>
			""",
		)
		assertContains(component.jvm, "Island(\"A\", mapOf(\"item\" to item, \"count\" to count, \"onSave\" to onSave, \"attributes\" to attributes)) {")
		assertFalse("Island(" in component.js)
		val island = assertNotNull(component.island)
		assertContains(island.jvm, "props.prop(\"item\", serializer<Item>())")
		assertContains(island.jvm, "props.prop(\"count\", serializer<Int>())")
		assertContains(island.jvm, "props.unsupported(\"onSave\")")
		assertContains(island.jvm, "props.unsupported(\"attributes\")")
		assertContains(island.js, "item = props.required(\"item\", Item.serializer())")
		/** A type JSON holds as it is is read without a serializer. */
		assertContains(island.js, "count = props.plain<Int>(\"count\")")
		assertFalse("serializer<Int>" in island.js)
		val lists = compiled("<script kotlin>\nprop val tags: List<String>\nprop val maybe: List<Int>? = null\n</script>\n<button onclick {}>x</button>").island!!
		assertContains(lists.js, "tags = props.plainListRequired<String>(\"tags\")")
		assertContains(lists.js, "maybe = props.prop(\"maybe\", ListSerializer(Int.serializer()).nullable)")
		/** `NaN` and the infinities cross as text, so what can hold them is read as a number. */
		val numbers = compiled("<script kotlin>\nprop val ratio: Double\nprop val points: List<Float?>\n</script>\n<button onclick {}>x</button>").island!!
		assertContains(numbers.js, "ratio = props.numberRequired<Double>(\"ratio\")")
		assertContains(numbers.js, "points = props.numberListRequired<Float?>(\"points\")")
		/** The browser gets the serializers written out, since `serializer<T>()` looks one up when the page runs, which brings the whole library in. */
		for ((type, code) in listOf(
			"Item" to "Item.serializer()", "model.Item" to "model.Item.serializer()", "List<Item>" to "ListSerializer(Item.serializer())",
			"Map<String, List<Int>>" to "MapSerializer(String.serializer(), ListSerializer(Int.serializer()))", "Set<Item?>" to "SetSerializer(Item.serializer().nullable)",
			"Double?" to "Double.serializer().nullable", "Pair<Int, Int>" to "serializer<Pair<Int, Int>>()", "Page<Item>" to "serializer<Page<Item>>()",
		)) assertEquals(code, serializerCode(type), type)
		assertFalse("onSave" in island.js)
		assertContains(island.js, "import model.Item")
		assertFalse("web.html" in island.jvm)
	}

	@Test
	fun anIslandTakesItsMarkupWithoutParametersFromThePage() {
		val component = compiled(
			"""
			<script kotlin>
				prop val children: @Markup () -> Unit
				prop val footer: (@Markup () -> Unit)? = null
				prop val row: @Markup (String) -> Unit
			</script>
			<button onclick {}>@children()</button>
			""",
		)
		assertEquals(setOf("children", "footer"), component.client.slotProps)
		assertContains(component.jvm, "val children: () -> Unit by IslandSlot(\"children\", children)\n")
		assertContains(component.jvm, "prop(IslandSlot(\"footer\", footer), lazy { null })")
		assertFalse("IslandSlot(\"row\"" in component.jvm)
		assertFalse("IslandSlot" in component.js)
		val island = component.island!!
		assertContains(island.jvm, "props.slot(\"children\")")
		assertContains(island.jvm, "props.slot(\"footer\")")
		assertContains(island.jvm, "props.unsupported(\"row\")")
		assertContains(island.js, "children = props.slotRequired(\"children\")")
		assertContains(island.js, "footer = props.slot(\"footer\")")
	}

	@Test
	fun aServerComponentHasNoIslandCode() {
		val component = compiled("<script kotlin>\nprop val title: String\n</script>\n<h1>{title}</h1>")
		assertNull(component.island)
		assertFalse("Island(" in component.jvm)
	}

	/** A component with a rest prop, so that attributes of a call that no prop names go to it. */
	private fun componentProps() = componentIndex(
		listOf(LitheSource("src/Card.lithe", "<script kotlin>\n*prop val attributes: Attributes<HTMLDivElement>\n</script>\n<div {*attributes}></div>")),
	).getValue("Card")
}
