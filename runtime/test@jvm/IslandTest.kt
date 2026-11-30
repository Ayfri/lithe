package io.github.ayfri.lithe

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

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
		assertEquals("<button>count</button>", renderPage { counter(start = { 1 }, onSave = { { } }) }.body)
		assertEquals("<button>count</button>", renderPage(mapOf("Other" to { })) { counter() }.body)
	}

	@Test
	fun islandsDontNest() {
		val page = renderPage(islands) {
			Island("Counter", mapOf("start" to { 1 })) { counter(start = { 2 }) }
		}
		assertEquals("<!--lithe:Counter {\"start\":1}--><button>count</button><!--/lithe-->", page.body)
	}

	@Test
	fun aFunctionCantBeGivenToTheBrowser() {
		val error = assertFailsWith<IllegalStateException> { renderPage(islands) { counter(onSave = { { } }) } }
		assertEquals(true, "onSave" in error.message.orEmpty() && "Counter" in error.message.orEmpty())
	}
}
