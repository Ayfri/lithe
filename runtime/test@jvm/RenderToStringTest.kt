package io.github.ayfri.lithe

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RenderToStringTest {
	@Test
	fun keepsAttributeOrderAndRendersNullAndEmptyValues() {
		val html = renderToString {
			Element("button", { attr("type", "button"); attr("title", null); attr("disabled", "") })
		}
		assertEquals("""<button type="button" disabled></button>""", html)
	}

	context(_: Ui)
	private fun options(vararg values: String) = values.forEach { value -> Element("option", { attr("value", value) }) { Text(value) } }

	@Test
	fun aBoundSelectMarksTheOptionsThatHoldItsValue() {
		val single = renderToString {
			Element("select", { attr("id", "city"); attr("lithe:value", "lyon") }) { options("paris", "lyon", "nice") }
		}
		assertEquals("""<select id="city"><option value="paris">paris</option><option value="lyon" selected>lyon</option><option value="nice">nice</option></select>""", single)
		val many = renderToString {
			Element("select", { attr("multiple", ""); attr("lithe:values", "paris\u001fnice\u001f") }) { options("paris", "lyon", "nice") }
			Element("option", { attr("value", "paris") })
		}
		assertEquals(
			"""<select multiple><option value="paris" selected>paris</option><option value="lyon">lyon</option><option value="nice" selected>nice</option></select>""" +
				"""<option value="paris"></option>""",
			many,
		)
		/** An empty list picks nothing, a list of the empty value picks it: `joinToString` alone writes both as an empty text. */
		val none = renderToString { Element("select", { attr("multiple", ""); attr("lithe:values", "") }) { options("", "a") } }
		assertEquals("""<select multiple><option value></option><option value="a">a</option></select>""", none)
		val empty = renderToString { Element("select", { attr("multiple", ""); attr("lithe:values", "\u001f") }) { options("", "a") } }
		assertEquals("""<select multiple><option value selected></option><option value="a">a</option></select>""", empty)
		/** Nothing is picked, or the option marks itself: the server writes what it is given. */
		assertEquals("""<select><option value="a"></option></select>""", renderToString { Element("select") { Element("option", { attr("value", "a") }) } })
		assertEquals(
			"""<select><option value="a" selected></option></select>""",
			renderToString { Element("select", { attr("lithe:value", "b") }) { Element("option", { attr("value", "a"); attr("selected", "") }) } },
		)
	}

	/** What a spread gives them, which have no such attribute in HTML. */
	@Test
	fun aValueIsTheTextOfATextareaAndThePickOfASelect() {
		assertEquals("""<textarea id="bio">a &lt; b</textarea>""", renderToString { Element("textarea", { attr("id", "bio"); attr("value", "a < b") }) })
		assertEquals(
			"""<select><option value="a">a</option><option value="b" selected>b</option></select>""",
			renderToString { Element("select", { attr("value", "b") }) { options("a", "b") } },
		)
		assertFailsWith<IllegalArgumentException> { renderToString { Element("textarea", { attr("value", "a") }) { Text("b") } } }
	}

	@Test
	fun anOptionWithoutAValueHoldsItsText() {
		val html = renderToString {
			Element("select", { attr("lithe:value", "Salt & <pepper>") }) {
				Element("option") { Text("Salt") }
				/** The browser reads the text with its blanks collapsed, the comments and tags around it aside. */
				Element("option", { attr("title", "a>b") }) {
					Text("\n\tSalt &")
					Comment("x")
					StaticHtml("<span title=\">\"> &lt;pepper> </span>")
				}
			}
		}
		assertEquals(
			"<select><option>Salt</option><option title=\"a>b\" selected>\n\tSalt &amp;<!--x--><span title=\">\"> &lt;pepper> </span></option></select>",
			html,
		)
	}

	@Test
	fun aTryWritesItsContentOrTheFallbackInItsPlace() {
		val fine = renderToString { Element("main") { Try({ Element("p") { Text("ok") } }) { _, _ -> Text("caught") } } }
		assertEquals("<main><!--[--><p>ok</p><!--]--></main>", fine)
		/** What the content wrote before it threw is taken back, and the page goes on after the fallback. */
		val thrown = renderToString {
			Element("main") {
				Try({
					Element("p") { Text("partial") }
					error("boom")
				}) { failure, retry ->
					Element("b") { Text(failure().message.orEmpty()) }
					retry()
				}
				Element("i") { Text("after") }
			}
		}
		assertEquals("<main><!--[--><b>boom</b><!--]--><i>after</i></main>", thrown)
		/** Without a fallback nothing takes the place of the content. */
		val skipped = renderToString { Element("main") { Try({ Element("p") { Text("partial") }; error("boom") }); Element("i") { Text("after") } } }
		assertEquals("<main><!--[--><!--]--><i>after</i></main>", skipped)
		/** A fallback that throws goes up to the next `Try`. */
		val nested = renderToString {
			Try({ Try({ error("inner") }) { _, _ -> error("fallback") } }) { failure, _ -> Text(failure().message.orEmpty()) }
		}
		assertEquals("<!--[-->fallback<!--]-->", nested)
		assertFailsWith<IllegalStateException> { renderToString { Try({ error("a") }) { _, _ -> error("b") } } }
	}

	/** The parser reads the content of these as text, where the comments that mark a `Try` would show, until the element ends. */
	@Test
	fun aTryInAnElementThatOnlyHoldsTextIsNotMarked() {
		val html = renderToString {
			Element("textarea") { Try({ Text("a") }) }
			Element("title") { Try({ error("x") }) { _, _ -> Text("b") } }
			Try({ Element("p") {} })
		}
		assertEquals("<textarea>a</textarea><title>b</title><!--[--><p></p><!--]-->", html)
	}

	/** Like in the browser, any error shows the fallback, a `TODO()` included, and the `<head>` elements of the content that failed go with it. */
	@Test
	fun aTryThatFailsTakesBackTheHeadOfItsContent() {
		val page = renderPage {
			Head { Element("title") { Text("Page") } }
			Try({
				Head { Element("title") { Text("Post") } }
				TODO()
			}) { _, _ -> Text("caught") }
		}
		assertEquals("<!--[-->caught<!--]-->", page.body)
		assertEquals("<title>Page</title>\n", page.head)
	}

	@Test
	fun escapesTextAndAttributesDifferently() {
		val html = renderToString {
			Element("p", { attr("title") { "x\"<&" } }) { Text("a < b & \"c\" > d") }
		}
		assertEquals("""<p title="x&quot;<&amp;">a &lt; b &amp; "c" > d</p>""", html)
	}

	@Test
	fun writesVoidElementsWithoutClosingTag() {
		val html = renderToString {
			Element("br")
			Element("img", { attr("src", "a"); attr("alt", "") })
		}
		assertEquals("""<br><img src="a" alt>""", html)
	}

	@Test
	fun omitsListeners() {
		val html = renderToString { Element("button", { on("click") { error("never called") } }) { Text("x") } }
		assertEquals("<button>x</button>", html)
	}

	@Test
	fun concatenatesNestedElementsWithoutWhitespace() {
		val html = renderToString {
			Element("ul") {
				Element("li") { Text("a") }
				Element("li") { Element("b") { Text { "b" } } }
			}
		}
		assertEquals("<ul><li>a</li><li><b>b</b></li></ul>", html)
	}

	@Test
	fun mergesAdjacentTextsAndSkipsEmptyOnes() {
		val html = renderToString {
			Element("p") {
				Text("a")
				Text("")
				Text { "b" }
			}
		}
		assertEquals("<p>ab</p>", html)
	}

	@Test
	fun writesStaticHtmlVerbatim() {
		val html = renderToString {
			Text("a")
			StaticHtml("<b>x&amp;</b>")
			Text("c")
		}
		assertEquals("a<b>x&amp;</b>c", html)
	}

	@Test
	fun doesNotEscapeScriptAndStyleText() {
		val html = renderToString {
			Element("script") { Text("if (a < b && c) {}") }
			Element("style") { Text("a > b { }") }
		}
		assertEquals("<script>if (a < b && c) {}</script><style>a > b { }</style>", html)
	}

	@Test
	fun refusesRawTextContainingItsOwnEndTag() {
		assertFailsWith<IllegalArgumentException> { renderToString { Element("style") { Text("a{}</STYLE><script>x</script>") } } }
		assertFailsWith<IllegalArgumentException> { renderToString { Element("script") { Text("</script") } } }
		assertFailsWith<IllegalArgumentException> { renderToString { RawElement("script") { "</script>" } } }
		assertFailsWith<IllegalArgumentException> {
			renderToString {
				Element("script") {
					Text("</scr")
					Text("ipt>")
				}
			}
		}
	}

	@Test
	fun writesSpreadAttributesAndLeavesNullOnesOut() {
		val html = renderToString {
			Element("a", { attributes { putAll(mapOf("href" to "/?a=1&b=\"2\"", "hidden" to "", "title" to null, "data-x:y.z" to "<")) } })
		}
		assertEquals("""<a href="/?a=1&amp;b=&quot;2&quot;" hidden data-x:y.z="<"></a>""", html)
	}

	/** A spread map can hold names that come from data, which must not turn into more markup. */
	@Test
	fun refusesAttributeNamesThatWouldWriteMoreMarkup() {
		for (name in listOf("", "x onload=alert(1)", "x><script>", "a=b", "a/b", "a\"b", "a'b", "a<b", "a\tb", "a\u0000b")) {
			assertFailsWith<IllegalArgumentException>(name) { renderToString { Element("p", { attributes { put(name, "v") } }) } }
		}
	}

	@Test
	fun collectsHeadElementsApartFromTheBody() {
		val page = renderPage {
			Head {
				Element("title") { Text { "a < b" } }
				RawElement("script", { attr("type", "application/ld+json") }) { "{\"a\": \"<b>\"}" }
			}
			Element("p") { Text("body") }
		}
		assertEquals("<p>body</p>", page.body)
		assertEquals("<title>a &lt; b</title>\n<script type=\"application/ld+json\">{\"a\": \"<b>\"}</script>\n", page.head)
	}

	/** The cases of Svelte's `head-title-*` samples, and the same rule for the meta elements of one name. */
	@Test
	fun theLatestHeadBlockWinsAndAPageHasOneTitle() {
		val page = renderPage {
			Head {
				Element("title") { Text("page") }
				Element("meta", { attr("name", "description"); attr("content", "page") })
				Element("meta", { attr("name", "author"); attr("content", "page") })
				Element("link", { attr("rel", "preload"); attr("href", "a") })
			}
			Head {
				Choose({ 0 }) { Element("title") { Text("first") } }
				Each({ listOf(1) }) { Element("title") { Text("each") } }
				Element("title") { Text("second") }
				Element("meta", { attr("property", "og:image"); attr("content", "1") })
				Element("meta", { attr("property", "og:image"); attr("content", "2") })
				Element("meta", { attr("name", "description"); attr("content", "child") })
				Element("link", { attr("rel", "preload"); attr("href", "a") })
			}
		}
		assertEquals(
			listOf(
				"<meta name=\"author\" content=\"page\">",
				"<link rel=\"preload\" href=\"a\">",
				"<title>second</title>",
				"<meta property=\"og:image\" content=\"1\">",
				"<meta property=\"og:image\" content=\"2\">",
				"<meta name=\"description\" content=\"child\">",
				"<link rel=\"preload\" href=\"a\">",
			),
			page.head.trimEnd().lines(),
		)
	}

	@Test
	fun removesFromTheTemplateWhatTheHeadReplaces() {
		val page = renderPage {
			Head {
				Element("title") { Text("new") }
				Element("meta", { attr("name", "description"); attr("content", "new") })
				Element("link", { attr("rel", "canonical"); attr("href", "new") })
			}
		}
		val template = "<head><!-- <title>kept</title> --><script>let a = \"<title>\"</script><TITLE lang=en>old</TITLE>" +
			"<meta charset=\"utf-8\"><meta content=\"a > b\" name='description'><meta name=viewport content=x><link rel=icon href=i>" +
			"<link href=old rel=canonical></head><body><svg><title>icon</title></svg></body>"
		assertEquals(
			"<head><!-- <title>kept</title> --><script>let a = \"<title>\"</script>" +
				"<meta charset=\"utf-8\"><meta name=viewport content=x><link rel=icon href=i></head><body><svg><title>icon</title></svg></body>",
			page.removeReplaced(template),
		)
		assertEquals(template, renderPage { Element("p") }.removeReplaced(template))
	}

	@Test
	fun writesThePageIntoItsTemplate() {
		val page = renderPage {
			Head { Element("title") { Text("new") } }
			Element("p") { Text("{{lithe.app}}") }
		}
		val template = "<head><title>old</title><meta content=\"{{lithe.app}}\"></head><body><main id=\"app\">{{lithe.app}}</main></body>"
		assertEquals(
			"<head><meta content=\"{{lithe.app}}\"><title>new</title>\n<link rel=stylesheet href=a.css></head>" +
				"<body><main id=\"app\"><p>{{lithe.app}}</p></main></body>",
			page.document(template, "<link rel=stylesheet href=a.css>"),
		)
	}

	@Test
	fun escapesCarriageReturnsInTextAndAttributes() {
		val html = renderToString { Element("p", { attr("title", "a\r\nb") }) { Text("c\r\nd") } }
		assertEquals("<p title=\"a&#13;\nb\">c&#13;\nd</p>", html)
	}

	@Test
	fun doublesTheNewlineTheParserDropsAfterPreAndTextarea() {
		val html = renderToString {
			Element("pre") { Text("\nx") }
			Element("textarea") { Text("y") }
			Element("pre") { Element("b") { Text("\nz") } }
		}
		assertEquals("<pre>\n\nx</pre><textarea>y</textarea><pre><b>\nz</b></pre>", html)
	}

	@Test
	fun rendersCurrentStateDerivedValuesAndControlFlow() {
		val html = renderToString {
			var count by state(1)
			val doubled by derived { count * 2 }
			val items by derived { listOf("a", "b") }
			Element("p") { Text { "$doubled" } }
			count += 1
			Element("ul") { Each({ items }) { item -> Element("li") { Text { "${item()}$doubled" } } } }
			Choose({ if (count > 5) 0 else if (count > 1) 1 else -1 }) { branch ->
				Element("p") { Text(if (branch == 0) "huge" else "big") }
			}
		}
		assertEquals("<p>2</p><ul><li>a4</li><li>b4</li></ul><p>big</p>", html)
	}

	@Test
	fun aKeyRendersItsContentOnce() {
		assertEquals("<p>a</p>", renderToString { Key({ 1 }) { Element("p") { Text("a") } } })
	}

	@Test
	fun awaitWaitsForTheValueAndMarksItsContent() {
		val html = renderToString {
			Element("p") {
				Text("a")
				Await({ 1 }) { value -> Text { "${value()}" } }
				/** A loader that resumes later, from another thread. */
				Await({ suspendCoroutine { continuation -> thread { continuation.resume("later") } } }, pending = { Text("pending") }) { value -> Text(value) }
				Await<String>({ error("broken") }, catch = { failure -> Text { failure().message.orEmpty() } }) { value -> Text(value) }
			}
		}
		assertEquals("<p>a<!--[-->1<!--]--><!--[-->later<!--]--><!--[-->broken<!--]--></p>", html)
		assertEquals("lost", assertFailsWith<IllegalStateException> { renderToString { Await<Int>({ error("lost") }) {} } }.message)
	}

	@Test
	fun rendersConcurrentlyLikeSequentially() {
		val expected = renderToString { Page(7) }
		val pool = Executors.newFixedThreadPool(8)
		try {
			val results = pool.invokeAll(List(64) { Callable { renderToString { Page(7) } } }).map { it.get() }
			assertEquals(List(64) { expected }, results)
		} finally {
			pool.shutdown()
		}
	}
}

/** Shared by every render, the concurrent ones must not subscribe to it. */
private val title by derived { "page" }

context(_: Ui)
private fun Page(size: Int) {
	var count by state(0)
	count += size
	Element("main", { attr("class") { "c$count" } }) {
		Each({ List(size * 20) { it } }) { index -> Element("p") { Text { "$title ${index()}" } } }
	}
}
