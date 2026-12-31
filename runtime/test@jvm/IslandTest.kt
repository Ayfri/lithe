package io.github.ayfri.lithe

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IslandTest {
	private val islands: Map<String, (IslandProps) -> Unit> = mapOf(
		"Counter" to { props ->
			props.prop("start", serializer<Int>())
			props.prop("tags", ListSerializer(serializer<String>()))
			props.unsupported("onSave")
		},
	)

	context(_: Ui)
	private fun counter(start: (() -> Int)? = null, tags: (() -> List<String>)? = null, onSave: (() -> () -> Unit)? = null) {
		Island("Counter", mapOf("start" to start, "tags" to tags, "onSave" to onSave)) {
			Element("button") { Text("count") }
		}
	}

	@Test
	fun theContentOfAnIslandSitsBetweenTwoCommentsThatHoldItsProps() {
		val page = renderPage(islands) {
			Element("main") {
				Element("h1") { Text("Title") }
				counter(start = { 3 }, tags = { listOf("a", "b") })
			}
		}
		assertEquals("<main><h1>Title</h1><!--lithe:Counter {\"start\":3,\"tags\":[\"a\",\"b\"]}--><button>count</button><!--/lithe--></main>", page.body)
	}

	@Test
	fun aPropTheParentDidNotGiveIsLeftOut() {
		val page = renderPage(islands) { counter() }
		assertEquals("<!--lithe:Counter {}--><button>count</button><!--/lithe-->", page.body)
	}

	@Test
	fun noTextOfAPropCanEndTheCommentOrStartMarkup() {
		val page = renderPage(islands) { counter(tags = { listOf("-->", "<b>&</b>") }) }
		assertEquals(
			"<!--lithe:Counter {\"tags\":[\"--\\u003e\",\"\\u003cb\\u003e&\\u003c/b\\u003e\"]}--><button>count</button><!--/lithe-->",
			page.body,
		)
	}

	@Test
	fun aComponentThatIsNoIslandOfThePageIsRenderedAsItIs() {
		val page = renderPage(mapOf("Other" to { })) { counter() }
		assertEquals("<button>count</button>", renderPage { counter(start = { 1 }, onSave = { { } }) }.body)
		assertEquals("<button>count</button>", page.body)
		assertFalse(page.hasIslands)
		assertTrue(renderPage(islands) { counter() }.hasIslands)
	}

	@Test
	fun anIslandThatATryTakesBackLeavesNoIslandInThePage() {
		val page = renderPage(islands) {
			Try({
				counter()
				error("failed")
			}) { _, _ -> Text("fallback") }
		}
		assertEquals("fallback", page.body)
		assertFalse(page.hasIslands)
	}

	@Test
	fun islandsDontNest() {
		val page = renderPage(islands) {
			Island("Counter", mapOf("start" to { 1 })) { counter(start = { 2 }) }
		}
		assertEquals("<!--lithe:Counter {\"start\":1}--><button>count</button><!--/lithe-->", page.body)
	}

	/** A JavaScript number is exact up to 2^53, so a bigger `Long` crosses as text, wherever it sits. */
	@Test
	fun aLongAJavaScriptNumberCantHoldIsWrittenAsText() {
		val longs: Map<String, (IslandProps) -> Unit> = mapOf("Counter" to { props ->
			props.prop("start", serializer<Long>())
			props.prop("tags", ListSerializer(serializer<Long?>()))
			props.prop("byId", MapSerializer(serializer<Long>(), ListSerializer(serializer<Long>())))
			props.prop("ratio", serializer<Double>())
			props.prop("unsigned", serializer<ULong>())
		})
		val page = renderPage(longs) {
			val values = mapOf(
				"start" to { 9_007_199_254_740_993L },
				"tags" to { listOf(9_007_199_254_740_992L, -9_007_199_254_740_993L, null) },
				"byId" to { mapOf(9_007_199_254_740_993L to listOf(Long.MAX_VALUE, 1L)) },
				"ratio" to { 1.0e20 },
				"unsigned" to { ULong.MAX_VALUE },
			)
			Island("Counter", values) {}
		}
		assertEquals(
			"<!--lithe:Counter {\"start\":\"9007199254740993\",\"tags\":[9007199254740992,\"-9007199254740993\",null]," +
				"\"byId\":{\"9007199254740993\":[\"9223372036854775807\",1]},\"ratio\":1.0E20,\"unsigned\":\"18446744073709551615\"}--><!--/lithe-->",
			page.body,
		)
	}

	/** JSON has no `NaN` nor infinities, so they cross as text, which the browser reads back as numbers. */
	@Test
	fun numbersJsonHasNoneForAreWrittenAsText() {
		val numbers: Map<String, (IslandProps) -> Unit> = mapOf("Counter" to { props ->
			props.prop("ratio", serializer<Double>())
			props.prop("ratios", ListSerializer(serializer<Float?>()))
		})
		val page = renderPage(numbers) {
			Island("Counter", mapOf("ratio" to { Double.NaN }, "ratios" to { listOf(Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, null) })) {}
		}
		assertEquals("<!--lithe:Counter {\"ratio\":\"NaN\",\"ratios\":[\"Infinity\",\"-Infinity\",null]}--><!--/lithe-->", page.body)
	}

	context(_: Ui)
	private fun card(open: Boolean, children: () -> () -> Unit, footer: (() -> (() -> Unit)?)? = null) {
		Island("Card", mapOf("children" to children, "footer" to footer)) {
			val children: () -> Unit by IslandSlot("children", children)
			val footer: (() -> Unit)? by prop(IslandSlot("footer", footer), lazy { null })
			Element("section") { if (open) children() }
			footer?.invoke()
		}
	}

	private val cards: Map<String, (IslandProps) -> Unit> = mapOf("Card" to { props -> props.slot("children"); props.slot("footer") })

	@Test
	fun theMarkupAnIslandIsGivenIsMarkedWhereItRendersIt() {
		val page = renderPage(cards) { card(open = true, children = { { Element("p") { Text("body") } } }) }
		assertEquals("<!--lithe:Card {\"children\":1}--><section><!--lithe-slot--><p>body</p><!--/lithe-slot--></section><!--/lithe-->", page.body)
	}

	@Test
	fun markupTheIslandDoesntRenderGoesInATemplateAfterIt() {
		val page = renderPage(cards) { card(open = false, children = { { Text("hidden") } }, footer = { { Text("end") } }) }
		assertEquals(
			"<!--lithe:Card {\"children\":1,\"footer\":1}--><section></section><!--lithe-slot-->end<!--/lithe-slot--><!--/lithe-->" +
				"<template lithe-slot=\"children\">hidden</template>",
			page.body,
		)
	}

	/** The browser needs the markup to render it, where its content may not throw. */
	@Test
	fun markupThatATryTakesBackGoesInTheTemplate() {
		val page = renderPage(cards) {
			Island("Card", mapOf("children" to { { Text("x") } })) {
				val children: () -> Unit by IslandSlot("children", { { Text("x") } })
				Try({
					children()
					error("failed")
				}) { _, _ -> Text("fallback") }
			}
		}
		assertEquals("<!--lithe:Card {\"children\":1}--><!--[-->fallback<!--]--><!--/lithe--><template lithe-slot=\"children\">x</template>", page.body)
	}

	@Test
	fun markupIsLeftAsItIsOutsideAnIsland() {
		assertEquals("<section><p>body</p></section>", renderPage { card(open = true, children = { { Element("p") { Text("body") } } }) }.body)
		/** A component inside an island is hydrated with it, so the markup it is given isn't marked. */
		val page = renderPage(cards + islands) { counter(); Island("Counter", mapOf()) { card(open = true, children = { { Text("x") } }) } }
		assertEquals("<!--lithe:Counter {}--><button>count</button><!--/lithe--><!--lithe:Counter {}--><section>x</section><!--/lithe-->", page.body)
	}

	@Test
	fun aFunctionCantBeGivenToTheBrowser() {
		val error = assertFailsWith<IllegalStateException> { renderPage(islands) { counter(onSave = { { } }) } }
		assertEquals(true, "onSave" in error.message.orEmpty() && "Counter" in error.message.orEmpty())
	}
}
