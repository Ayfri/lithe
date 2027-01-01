package io.github.ayfri.lithe.ktor

import io.github.ayfri.lithe.Await
import io.github.ayfri.lithe.Element
import io.github.ayfri.lithe.Head
import io.github.ayfri.lithe.Island
import io.github.ayfri.lithe.IslandProps
import io.github.ayfri.lithe.SiteComponents
import io.github.ayfri.lithe.Text
import io.github.ayfri.lithe.Ui
import io.github.ayfri.lithe.requestCookie
import io.github.ayfri.lithe.requestQuery
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the Gradle plugin generates for a project, listed in `META-INF/services` of the test resources. */
class TestComponents : SiteComponents {
	override val islands: Map<String, (IslandProps) -> Unit> = mapOf("Counter" to { props -> props.prop("start", serializer<Int>()) })
	override val stylesheet = "p{color:red}"
}

context(_: Ui)
private fun Counter(start: () -> Int) = Island("Counter", mapOf("start" to start)) {
	Element("button") { Text { "${start()}" } }
}

/** What the compiler writes for `window.query` and `document.cookie`. */
context(_: Ui)
private fun Kept() {
	val page by requestQuery("page", 1)
	val order by requestQuery("order", Order.Newest)
	val tags by requestQuery("tags", emptyList(), { it.joinToString(",") }, { text -> text.split(",").onEach { require(it.isNotEmpty()) } })
	val name by requestCookie("full name", "nobody", days = 30)
	Text { "$page $order $tags $name" }
}

private enum class Order { Newest, Oldest }

class LitheTest {
	/** Outside development mode unless [development], which a test application is in by default. */
	private fun ApplicationTestBuilder.serve(development: Boolean = false, path: String = "/lithe") {
		serverConfig { developmentMode = development }
		install(Lithe) { this.path = path }
		routing {
			get("/") {
				call.respondLithe {
					Head { Element("title") { Text("Home") } }
					Element("p") { Text("Hello") }
				}
			}
			get("/counter") { call.respondLithe { Counter(start = { 2 }) } }
			get("/missing") { call.respondLithe(HttpStatusCode.NotFound) { Element("p") { Text("Not found") } } }
		}
	}

	private fun links(html: String, prefix: String) = Regex("\"(/lithe/app\\.[0-9a-f]{12}\\.$prefix)\"").findAll(html).map { it.groupValues[1] }.toList()

	@Test
	fun aPageIsRenderedIntoTheTemplateAndLinksTheStylesheet() = testApplication {
		serve()
		val html = client.get("/").bodyAsText()
		val css = links(html, "css").single()
		assertEquals(
			"<!doctype html>\n<html><head><meta charset=\"utf-8\">\n<title>Home</title>\n<link rel=\"stylesheet\" href=\"$css\">\n</head>" +
				"<body><main id=\"app\"><p>Hello</p></main></body></html>\n",
			html,
		)
		val response = client.get(css)
		assertEquals("p{color:red}", response.bodyAsText())
		assertEquals("public, max-age=31536000, immutable", response.headers[HttpHeaders.CacheControl])
	}

	/** A link without a leading slash would be looked up beside the page, `/blog/assets` from `/blog/a`. */
	@Test
	fun theAssetsAreLinkedFromTheRootHoweverThePathIsWritten() {
		for ((written, served) in listOf("assets" to "/assets", "" to "")) testApplication {
			serve(path = written)
			val css = Regex("href=\"([^\"]*\\.css)\"").find(client.get("/").bodyAsText())!!.groupValues[1]
			assertTrue(css.startsWith("$served/app."), css)
			assertEquals("p{color:red}", client.get(css).bodyAsText())
		}
	}

	@Test
	fun onlyAPageWithAnIslandLoadsTheClient() = testApplication {
		serve()
		assertTrue(links(client.get("/").bodyAsText(), "mjs").isEmpty())
		val html = client.get("/counter").bodyAsText()
		assertTrue("<!--lithe:Counter {\"start\":2}--><button>2</button><!--/lithe-->" in html)
		val script = links(html, "mjs").single()
		assertTrue("<script type=\"module\" src=\"$script\"></script>" in html)
		assertEquals("console.log(\"client\")\n", client.get(script).bodyAsText())
	}

	@Test
	fun inDevelopmentModeAPageReloadsOnceAnotherInstanceAnswers() = testApplication {
		serve(development = true)
		val html = client.get("/").bodyAsText()
		val instance = client.get("/lithe/instance").bodyAsText()
		assertTrue("let seen = \"$instance\";" in html && "fetch(\"/lithe/instance\")" in html)
		val module = client.get("/lithe/dev/main.mjs")
		assertEquals("console.log(\"development client\")\n", module.bodyAsText())
		assertEquals("no-cache", module.headers[HttpHeaders.CacheControl])
		assertEquals(HttpStatusCode.NotFound, client.get("/lithe/dev/missing.mjs").status)
		assertEquals(HttpStatusCode.NotFound, client.get("/lithe/dev/..%2F..%2FMETA-INF%2Fservices%2Fio.github.ayfri.lithe.SiteComponents").status)
		assertEquals(HttpStatusCode.NotFound, client.get("/lithe/dev/..%2Fapp.mjs").status)
	}

	@Test
	fun outsideDevelopmentModeAPageHasNoReloadScript() = testApplication {
		serve()
		assertTrue("/lithe/instance" !in client.get("/").bodyAsText())
		assertEquals(HttpStatusCode.NotFound, client.get("/lithe/instance").status)
		assertEquals(HttpStatusCode.NotFound, client.get("/lithe/dev/main.mjs").status)
	}

	@Test
	fun theKeptValuesStartFromTheOnesOfTheRequest() = testApplication {
		serve()
		routing { get("/kept") { call.respondLithe { Kept() } } }
		suspend fun body(query: String, cookie: String = "") =
			client.get("/kept$query") { header(HttpHeaders.Cookie, cookie) }.bodyAsText().substringAfter("id=\"app\">").substringBefore("</main>")
		assertEquals("1 Newest [] nobody", body(""))
		assertEquals("3 Oldest [a b, é] Zoé; 100%", body("?page=3&order=Oldest&tags=a+b,%C3%A9", "a=1; full%20name=Zo%C3%A9%3B%20100%25"))
		/** What a visitor writes in the URL never breaks the page. */
		assertEquals("1 Newest [] nobody", body("?page=two&order=newest&tags=,", "full%20name=100%"))
	}

	@Test
	fun anAwaitWithAPendingFollowsThePage() = testApplication {
		serve()
		val value = CompletableDeferred<Int>()
		routing {
			get("/stream") { call.respondLithe(HttpStatusCode.Accepted) { Await({ value.await() }, pending = { Text("Loading") }) { Counter(start = it) } } }
			get("/quick") { call.respondLithe { Await({ 1 }, pending = { Text("Loading") }) { Counter(start = it) } } }
		}
		client.prepareGet("/stream").execute { response ->
			assertEquals(HttpStatusCode.Accepted, response.status)
			assertEquals("no", response.headers["X-Accel-Buffering"])
			val channel = response.bodyAsChannel()
			val buffer = ByteArray(10_000)
			val first = buffer.decodeToString(0, channel.readAvailable(buffer))
			assertTrue(first.endsWith("<main id=\"app\"><!--[1-->Loading<!--]1--></main>"), first)
			assertTrue(links(first, "mjs").isEmpty())
			value.complete(4)
			var rest = ""
			while (true) rest += buffer.decodeToString(0, channel.readAvailable(buffer).takeIf { it >= 0 } ?: break)
			assertTrue(rest.startsWith("<template lithe-for=\"1\"><!--lithe:Counter {\"start\":4}--><button>4</button><!--/lithe--></template><script>"), rest)
			/** The first island of the page came after its head. */
			assertEquals(1, links(rest, "mjs").size)
			assertTrue(rest.endsWith("</script>\n</body></html>\n"), rest)
		}
		val quick = client.get("/quick").bodyAsText()
		assertTrue("<!--[--><!--lithe:Counter {\"start\":1}-->" in quick && "Loading" !in quick)
	}

	@Test
	fun theLinksOfAPageAreLoadedAheadWhenAsked() {
		for (asked in listOf(true, false)) testApplication {
			serverConfig { developmentMode = false }
			install(Lithe) { preloadLinks = asked }
			routing { get("/") { call.respondLithe { Element("a") { Text("Next") } } } }
			assertEquals(asked, "<script type=\"speculationrules\">{\"prefetch\":" in client.get("/").bodyAsText())
		}
	}

	@Test
	fun aPageTakesTheStatusItIsGiven() = testApplication {
		serve()
		val response = client.get("/missing")
		assertEquals(HttpStatusCode.NotFound, response.status)
		assertTrue("<p>Not found</p>" in response.bodyAsText())
	}
}
