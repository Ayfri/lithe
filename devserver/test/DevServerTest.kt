package io.github.ayfri.lithe.devserver

import io.github.ayfri.lithe.builder.Build
import io.github.ayfri.lithe.builder.BuildResult
import io.github.ayfri.lithe.builder.buildResult
import java.io.BufferedReader
import java.net.Socket
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.concurrent.thread
import kotlin.io.path.createDirectories
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.milliseconds

class DevServerTest {
	private val base = Files.createTempDirectory("lithe-dev")
	private val root = base.resolve("site").createDirectories()
	private val opened = mutableListOf<AutoCloseable>()
	private val passing = Build { BuildResult(true, "", 1) }
	private val failing = Build { BuildResult(false, "boom", 1) }
	private val versionInPage = Regex("""client\.js\?v=([^"]+)""")

	init {
		base.resolve("secret.txt").writeText("top-secret")
		root.resolve("index.html").writeText("<html><head></head><body>hi</body></html>")
		root.resolve("style.css").writeText("body{}")
	}

	@AfterTest
	fun closeAll() = opened.forEach(AutoCloseable::close)

	private fun serve(build: Build? = null, roots: List<Path> = listOf(root), moduleDir: Path? = null, watch: List<Path> = emptyList()) =
		DevServer(DevServerOptions(roots, watch, root, moduleDir, root.resolve("kotlin"), root, "127.0.0.1", 0, 50.milliseconds), build).also {
			it.start()
			opened += it
		}

	private fun module(): Pair<Path, Path> {
		val module = base.resolve("app").createDirectories()
		return module to module.resolve("resources").createDirectories()
	}

	private class Response(val status: Int, val headers: Map<String, String>, val body: String)

	/** Sends a raw request to be able to send paths and headers an HTTP client would normalize. */
	private fun request(server: DevServer, line: String, host: String = "127.0.0.1", accept: String? = null): Response = Socket("127.0.0.1", server.port).use { socket ->
		socket.soTimeout = 5000
		val acceptHeader = accept?.let { "Accept: $it\r\n" }.orEmpty()
		socket.getOutputStream().write("$line HTTP/1.1\r\nHost: $host\r\n${acceptHeader}Connection: close\r\n\r\n".toByteArray())
		val (head, body) = socket.getInputStream().readAllBytes().decodeToString().split("\r\n\r\n", limit = 2)
		val lines = head.lines()
		Response(
			status = lines.first().split(' ')[1].toInt(),
			headers = lines.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() },
			body = body,
		)
	}

	private class EventStream(server: DevServer) : AutoCloseable {
		private val socket = Socket("127.0.0.1", server.port).apply {
			soTimeout = 5000
			getOutputStream().write("GET /__lithe/events HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
		}
		private val reader: BufferedReader = socket.getInputStream().bufferedReader()

		private fun readLine() = reader.readLine() ?: fail("The event stream closed")

		/** Lines up to and including the first one equal to [line], the test fails if the stream ends before. */
		fun readUntil(line: String): List<String> {
			val lines = mutableListOf<String>()
			while (true) {
				val next = readLine()
				lines += next
				if (next == line) return lines
			}
		}

		fun nextEvent() = generateSequence { readLine() }.first { it.startsWith("event: ") }

		/** The version carried by the `hello` event. */
		fun hello(): String {
			readUntil("event: hello")
			return readLine().removePrefix("data: ")
		}

		override fun close() = socket.close()
	}

	private fun stream(server: DevServer) = EventStream(server).also { opened += it }

	@Test
	fun htmlGetsTheClientAndNoStore() {
		val response = request(serve(), "GET /")
		assertEquals(200, response.status)
		assertContains(response.body, "/__lithe/client.js?v=")
		assertEquals("no-store", response.headers["cache-control"])
	}

	@Test
	fun otherFilesAreServedUntouched() {
		val response = request(serve(), "GET /style.css")
		assertEquals("text/css; charset=utf-8", response.headers["content-type"])
		assertEquals("body{}", response.body)
	}

	@Test
	fun clientScriptIsServedAsJavaScript() {
		val response = request(serve(), "GET /__lithe/client.js?v=1")
		assertEquals(200, response.status)
		assertEquals("text/javascript; charset=utf-8", response.headers["content-type"])
		assertEquals("no-store", response.headers["cache-control"])
		assertContains(response.body, "const project = \"${root.invariantSeparatorsPathString}\"")
	}

	@Test
	fun encodedParentSegmentsDoNotEscapeTheRoot() {
		val response = request(serve(), "GET /%2e%2e/secret.txt")
		assertEquals(404, response.status)
		assertFalse("top-secret" in response.body)
	}

	@Test
	fun aRouteOfTheAppIsAnsweredWithItsPage() {
		val server = serve()
		for (route in listOf("/blog/a", "/about", "/user/jane.doe")) {
			val page = request(server, "GET $route", accept = "text/html,application/xhtml+xml")
			assertEquals(200, page.status, route)
			assertContains(page.body, "hi")
		}
		/** Neither an asset that isn't there nor a request that doesn't ask for a page is a route. */
		assertEquals(404, request(server, "GET /missing.css", accept = "text/css,*/*;q=0.1").status)
		assertEquals(404, request(server, "GET /blog/a", accept = "application/json").status)
		assertEquals(404, request(server, "GET /blog/a").status)
	}

	@Test
	fun foreignHostIsRejected() {
		assertEquals(403, request(serve(), "GET /", host = "evil.example").status)
	}

	@Test
	fun postIsRejected() {
		assertEquals(405, request(serve(), "POST /").status)
	}

	@Test
	fun directoryWithoutTrailingSlashRedirectsKeepingTheQuery() {
		root.resolve("docs").createDirectories().resolve("index.html").writeText("<html></html>")
		val server = serve()
		val redirect = request(server, "GET /docs?x=1")
		assertEquals(301, redirect.status)
		assertEquals("/docs/?x=1", redirect.headers["location"])
		assertEquals(200, request(server, "GET /docs/").status)
		assertEquals(200, request(server, "GET /docs/index.html").status)
	}

	@Test
	fun moduleModeReplacesTheScriptsPlaceholder() {
		val (module, resources) = module()
		resources.resolve("index.html").writeText("<html><head></head><body>{{kotlin.scripts}}</body></html>")
		val body = request(serve(roots = listOf(resources), moduleDir = module), "GET /").body
		assertContains(body, """<script type="module" src="/app.mjs"></script>""")
		assertFalse("{{kotlin.scripts}}" in body)
	}

	@Test
	fun cssChangeIsPushedToOpenTabs() {
		val server = serve()
		val tab = stream(server)
		tab.readUntil("event: hello")
		server.onChange(setOf(root.resolve("style.css")))
		assertContains(tab.readUntil("data: style.css"), "event: css")
	}

	@Test
	fun pageVersionMatchesHelloAndMovesWithEveryChange() {
		val server = serve()
		val first = versionInPage.find(request(server, "GET /").body)!!.groupValues[1]
		assertEquals(first, stream(server).hello())
		server.onChange(setOf(root.resolve("style.css")))
		val second = versionInPage.find(request(server, "GET /").body)!!.groupValues[1]
		assertNotEquals(first, second)
		assertEquals(second, stream(server).hello())
	}

	@Test
	fun initialBuildReloadsTabsThatConnectedBeforeItEnded() {
		val server = serve(passing)
		val tab = stream(server)
		val before = tab.hello()
		server.initialBuild()
		assertEquals("event: building", tab.nextEvent())
		assertEquals("event: reload", tab.nextEvent())
		assertNotEquals(before, stream(server).hello())
	}

	@Test
	fun failedBuildIsStickyForLateTabs() {
		val server = serve(failing)
		server.onChange(setOf(root.resolve("main.kt")))
		val late = stream(server)
		assertEquals("event: hello", late.nextEvent())
		assertEquals("event: build-error", late.nextEvent())
	}

	@Test
	fun successfulBuildReloadsLiveTabsAndSendsNoError() {
		val server = serve(passing)
		val live = stream(server)
		live.readUntil("event: hello")
		server.onChange(setOf(root.resolve("main.kt")))
		assertEquals("event: building", live.nextEvent())
		assertEquals("event: reload", live.nextEvent())
		val late = stream(server)
		late.readUntil("event: hello")
		server.onChange(setOf(root.resolve("style.css")))
		assertEquals("event: building", late.nextEvent())
		assertEquals("event: css", late.nextEvent())
	}

	@Test
	fun tabsAreToldABuildRunsEvenWhenTheyConnectDuringIt() {
		val started = CountDownLatch(1)
		val release = CountDownLatch(1)
		val server = serve(Build {
			started.countDown()
			release.await()
			BuildResult(true, "", 1)
		})
		val live = stream(server)
		live.readUntil("event: hello")
		val change = thread { server.onChange(setOf(root.resolve("main.kt"))) }
		assertTrue(started.await(5, SECONDS))
		assertEquals("event: building", live.nextEvent())
		val late = stream(server)
		assertEquals("event: hello", late.nextEvent())
		assertEquals("event: building", late.nextEvent())
		release.countDown()
		change.join()
		assertEquals("event: reload", late.nextEvent())
		val after = stream(server)
		after.readUntil("event: hello")
		/** The first successful build is cold and tells nothing, the next one gives the time that fills the indicator. */
		fun announced(): List<String> {
			server.onChange(setOf(root.resolve("main.kt")))
			return after.readUntil("event: building") + after.readUntil("")
		}
		assertTrue("data: " in announced())
		assertTrue("data: 1" in announced())
	}

	@Test
	fun aBuildThatThrowsShowsTheErrorAndTheServerKeepsWatching() {
		var failure: Throwable? = NoSuchFileException("src/App.lithe")
		val server = serve(Build {
			buildResult {
				failure?.let { throw it }
				true
			}
		})
		val tab = stream(server)
		tab.readUntil("event: hello")
		server.onChange(setOf(root.resolve("main.kt")))
		assertEquals("event: building", tab.nextEvent())
		assertEquals("event: build-error", tab.nextEvent())
		assertTrue(tab.readUntil("").any { "NoSuchFileException" in it })
		failure = StackOverflowError()
		server.onChange(setOf(root.resolve("main.kt")))
		assertEquals("event: building", tab.nextEvent())
		assertEquals("event: build-error", tab.nextEvent())
		assertTrue(tab.readUntil("").any { "StackOverflowError" in it })
		failure = null
		server.onChange(setOf(root.resolve("main.kt")))
		assertEquals("event: building", tab.nextEvent())
		assertEquals("event: reload", tab.nextEvent())
	}

	@Test
	fun testEditsDoNotBuild() {
		var builds = 0
		val server = serve(
			Build {
				builds++
				BuildResult(true, "", 1)
			},
			watch = listOf(root),
		)
		server.onChange(setOf(root.resolve("test/MainTest.kt"), root.resolve("test@js/DomTest.kt"), root.resolve("testResources/data.json")))
		assertEquals(0, builds)
		server.onChange(setOf(root.resolve("src/main.kt")))
		assertEquals(1, builds)
	}

	/** With `--module .` the build writes inside the watched tree, which would start the next build without end. */
	@Test
	fun whatABuildWritesDoesNotBuild() {
		var builds = 0
		val server = serve(
			Build {
				builds++
				BuildResult(true, "", 1)
			},
			watch = listOf(root),
		)
		server.onChange(setOf(root.resolve("build"), root.resolve("build/lithe-dev/app/out/app.mjs")))
		assertEquals(0, builds)
		server.onChange(setOf(root.resolve("src/build/Page.kt")))
		assertEquals(1, builds)
	}

	@Test
	fun theChangedServedFilesDecideTheEvent() {
		val server = serve(Build { BuildResult(true, "", 1, served = setOf(root.resolve("app.css"))) })
		val tab = stream(server)
		tab.readUntil("event: hello")
		server.onChange(setOf(root.resolve("App.lithe")))
		assertEquals("event: building", tab.nextEvent())
		assertContains(tab.readUntil("data: app.css"), "event: css")
	}

	@Test
	fun resourceEditsSkipTheBuildUnlessAnErrorIsShowing() {
		val (module, resources) = module()
		val server = serve(failing, listOf(resources), module)
		val tab = stream(server)
		tab.readUntil("event: hello")
		server.onChange(setOf(resources.resolve("style.css")))
		assertEquals("event: css", tab.nextEvent())
		server.onChange(setOf(module.resolve("src/main.kt")))
		assertEquals("event: building", tab.nextEvent())
		assertEquals("event: build-error", tab.nextEvent())
		server.onChange(setOf(resources.resolve("style.css")))
		assertEquals("event: building", tab.nextEvent())
		assertEquals("event: build-error", tab.nextEvent())
	}
}
