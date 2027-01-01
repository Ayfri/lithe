package io.github.ayfri.lithe

import java.util.stream.IntStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class UniqueIdTest {
	context(_: Ui)
	private fun field() {
		val id = uniqueId()
		Element("input", { attr("id", id) })
	}

	context(_: Ui)
	private fun card(open: Boolean, children: () -> () -> Unit) {
		Island("Card", mapOf("children" to children)) {
			val children: () -> Unit by IslandSlot("children", children)
			field()
			if (open) children()
		}
	}

	private val cards: Map<String, (IslandProps) -> Unit> = mapOf("Card" to { props -> props.slot("children") })

	@Test
	fun eachCallGivesItsOwnIdAndARenderStartsAgain() {
		val render = { renderToString { field(); field() } }
		assertEquals("<input id=\"_1\"><input id=\"_2\">", render())
		assertEquals("<input id=\"_1\"><input id=\"_2\">", render())
	}

	@Test
	fun concurrentRendersDontShareTheirCount() {
		val render = { renderToString { repeat(100) { field() } } }
		val expected = render()
		for (page in IntStream.range(0, 200).parallel().mapToObj { render() }.toList()) assertEquals(expected, page)
	}

	/** The browser runs the islands alone, one after the other, and never the markup they are given nor what is around them. */
	@Test
	fun whatThePageOfIslandsDoesntHydrateIsSpelledApart() {
		val page = renderPage(cards) {
			field()
			card(open = true, children = { { field() } })
			card(open = false, children = { { field() } })
			field()
		}
		assertEquals(
			"<input id=\"_s1\">" +
				"<!--lithe:Card {\"children\":1}--><input id=\"_1\"><!--lithe-slot--><input id=\"_s2\"><!--/lithe-slot--><!--/lithe-->" +
				"<!--lithe:Card {\"children\":1}--><input id=\"_2\"><!--/lithe--><template lithe-slot=\"children\"><input id=\"_s3\"></template>" +
				"<input id=\"_s4\">",
			page.body,
		)
	}

	/** The browser replaces what the server wrote for an `@await`, so its content takes no number from what follows. */
	@Test
	fun theContentOfAnAwaitTakesNoNumberFromWhatFollows() {
		val body = renderToString {
			field()
			Await({ "value" }) { field() }
			Await<String>({ error("failed") }, catch = { field() }) {}
			field()
		}
		assertEquals("<input id=\"_1\"><!--[--><input id=\"_s1\"><!--]--><!--[--><input id=\"_s2\"><!--]--><input id=\"_2\">", body)
	}

	/** The browser draws the ids of the content before it throws, like the server, then builds the fallback apart. */
	@Test
	fun theFallbackOfATryTakesNoNumberBackFromItsContent() {
		val body = renderToString {
			Try({
				field()
				error("failed")
			}) { _, _ -> field() }
			field()
		}
		assertEquals("<!--[--><input id=\"_s1\"><!--]--><input id=\"_2\">", body)
	}

	/** The second fallback throws too, which must leave the count of the page as it was for what follows. */
	@Test
	fun nestedTrysKeepTheCountOfWhatTheBrowserRunsAgain() {
		val body = renderToString {
			Try({
				Try({
					field()
					error("inner")
				}) { _, _ -> field() }
				field()
			})
			Try({
				Try({
					field()
					error("inner")
				}) { _, _ -> error("fallback") }
			}) { _, _ -> field() }
			field()
		}
		assertEquals("<!--[--><!--[--><input id=\"_s1\"><!--]--><input id=\"_2\"><!--]--><!--[--><input id=\"_s2\"><!--]--><input id=\"_4\">", body)
	}

	@Test
	fun anIslandSpellsItsAwaitAndItsFallbackApart() {
		val page = renderPage(cards) {
			Island("Card", emptyMap()) {
				field()
				Await({ "value" }) { field() }
				Try({
					field()
					error("failed")
				}) { _, _ -> field() }
				field()
			}
			field()
		}
		assertEquals(
			"<!--lithe:Card {}--><input id=\"_1\"><!--[--><input id=\"_s1\"><!--]--><!--[--><input id=\"_s2\"><!--]--><input id=\"_3\"><!--/lithe-->" +
				"<input id=\"_s3\">",
			page.body,
		)
	}

	/** A default is drawn when it is first read, and not at all when the parent gives a value. */
	@Test
	fun aPropDefaultDrawsAnIdWhenTheParentGivesNone() {
		context(_: Ui)
		fun labelled(given: (() -> String)? = null) {
			val id: String by prop(given, lazy { uniqueId() })
			Element("label", { attr("for") { id } })
			Element("input", { attr("id") { id } })
		}
		val body = renderToString {
			labelled()
			labelled { "mine" }
			labelled()
		}
		assertEquals(
			"<label for=\"_1\"></label><input id=\"_1\"><label for=\"mine\"></label><input id=\"mine\"><label for=\"_2\"></label><input id=\"_2\">",
			body,
		)
	}

	@Test
	fun aHeadTakesNone() {
		assertFailsWith<IllegalStateException> { renderPage { Head { uniqueId() } } }
	}
}
