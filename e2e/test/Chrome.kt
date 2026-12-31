package io.github.ayfri.lithe.e2e

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.io.path.exists
import kotlin.io.path.readLines

private const val TIMEOUT_SECONDS = 30L

/** A headless Chrome driven through the DevTools protocol. */
class Chrome private constructor(executable: Path) : AutoCloseable {
	private val profile = Files.createTempDirectory("lithe-chrome")
	private val process = ProcessBuilder(
		executable.toString(), "--headless=new", "--remote-debugging-port=0", "--remote-allow-origins=*", "--user-data-dir=$profile", "--no-first-run",
		"--no-default-browser-check", "about:blank",
	).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
	private val http = HttpClient.newHttpClient()

	/** Chrome writes the port it picked in this file once the protocol listens. */
	private val port: Int = profile.resolve("DevToolsActivePort").let { file ->
		val deadline = System.nanoTime() + SECONDS.toNanos(TIMEOUT_SECONDS)
		/** Reading fails while the file is missing, empty, or still held by Chrome, which Windows reports as an error. */
		var found: Int? = null
		while (found == null) {
			check(System.nanoTime() < deadline) { "Chrome did not open its DevTools port" }
			Thread.sleep(50)
			found = runCatching { file.readLines().first().toInt() }.getOrNull()
		}
		found
	}

	/** A new tab. */
	fun page(): Page {
		val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/json/new?about:blank")).PUT(HttpRequest.BodyPublishers.noBody()).build()
		val target = Json.parseToJsonElement(http.send(request, HttpResponse.BodyHandlers.ofString()).body()).jsonObject
		return Page(http, URI(target.getValue("webSocketDebuggerUrl").jsonPrimitive.content))
	}

	override fun close() {
		process.descendants().forEach(ProcessHandle::destroy)
		process.destroy()
		process.waitFor(TIMEOUT_SECONDS, SECONDS)
		profile.toFile().deleteRecursively()
	}

	companion object {
		private val CANDIDATES = listOf(
			"C:/Program Files/Google/Chrome/Application/chrome.exe",
			"/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
			"/usr/bin/google-chrome",
			"/usr/bin/chromium",
		)

		val executable: Path? = (listOfNotNull(System.getenv("CHROME")) + CANDIDATES).map { Path.of(it) }.firstOrNull { it.exists() }

		/** One browser for the whole test run. */
		val shared: Chrome by lazy { Chrome(executable!!).also { Runtime.getRuntime().addShutdownHook(Thread(it::close)) } }
	}
}

/** One tab, every call waits for its answer. */
class Page internal constructor(http: HttpClient, uri: URI) : AutoCloseable {
	private val answers = ConcurrentHashMap<Int, CompletableFuture<JsonObject>>()
	private val events = ConcurrentHashMap<String, CompletableFuture<JsonObject>>()
	private var nextId = 0

	/** How long a command may take to answer, which a benchmark of a slow page raises. */
	var answerSeconds = TIMEOUT_SECONDS

	private val socket: WebSocket = http.newWebSocketBuilder().buildAsync(uri, object : WebSocket.Listener {
		private val message = StringBuilder()

		override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
			message.append(data)
			if (last) {
				val json = Json.parseToJsonElement(message.toString()).jsonObject
				message.clear()
				val id = json["id"]
				if (id != null) answers.remove(id.jsonPrimitive.int)?.complete(json)
				else events.remove(json.getValue("method").jsonPrimitive.content)?.complete(json)
			}
			webSocket.request(1)
			return null
		}
	}).get(TIMEOUT_SECONDS, SECONDS)

	fun send(method: String, params: JsonObject = JsonObject(emptyMap())): JsonObject {
		val id = ++nextId
		val answer = CompletableFuture<JsonObject>().also { answers[id] = it }
		val message = buildJsonObject {
			put("id", id)
			put("method", method)
			put("params", params)
		}
		socket.sendText(message.toString(), true).get(TIMEOUT_SECONDS, SECONDS)
		val json = answer.get(answerSeconds, SECONDS)
		check("error" !in json) { "$method failed: ${json["error"]}" }
		return json.getValue("result").jsonObject
	}

	/** Runs [script] in every document before any script of the page. */
	fun beforeEveryLoad(script: String) {
		send("Page.enable")
		send("Page.addScriptToEvaluateOnNewDocument", buildJsonObject { put("source", script) })
	}

	fun navigate(url: String) = loads { send("Page.navigate", buildJsonObject { put("url", url) }) }

	/** Runs [action], which loads a page, and waits for its `load` event, which comes after the module scripts ran. */
	fun loads(action: () -> Unit) {
		val loaded = CompletableFuture<JsonObject>().also { events["Page.loadEventFired"] = it }
		action()
		loaded.get(TIMEOUT_SECONDS, SECONDS)
		frame()
	}

	/** The JSON value of a JavaScript [expression], promises awaited. */
	fun eval(expression: String): JsonElement {
		val result = send("Runtime.evaluate", buildJsonObject {
			put("expression", expression)
			put("awaitPromise", true)
			put("returnByValue", true)
		})
		check("exceptionDetails" !in result) { "$expression threw: ${result["exceptionDetails"]}" }
		return result.getValue("result").jsonObject["value"] ?: JsonNull
	}

	/** Waits for the next two frames, after which every state change is applied and painted. */
	fun frame() {
		eval("new Promise(done => requestAnimationFrame(() => requestAnimationFrame(() => done(true))))")
	}

	/** The text of the first element matching [selector], null when none does. */
	fun text(selector: String): String? = eval("document.querySelector(${quote(selector)})?.textContent ?? null").stringOrNull()

	fun string(expression: String): String? = eval(expression).stringOrNull()

	fun click(selector: String) {
		eval("document.querySelector(${quote(selector)}).click()")
		frame()
	}

	/** Presses [key] on what has the focus, like a user: [code] is its `keyCode` and [text] what it types, which Enter needs to press a button. */
	fun press(key: String, code: Int, text: String = key) {
		for (type in listOf("keyDown", "keyUp")) send("Input.dispatchKeyEvent", buildJsonObject {
			put("type", type)
			put("key", key)
			put("windowsVirtualKeyCode", code)
			if (type == "keyDown") put("text", text)
		})
		frame()
	}

	/** Composes [text] in what has the focus, as an input method does: [insert] ends the composition with what was picked. */
	fun compose(text: String) {
		send("Input.imeSetComposition", buildJsonObject {
			put("text", text)
			put("selectionStart", text.length)
			put("selectionEnd", text.length)
		})
		frame()
	}

	fun insert(text: String) {
		send("Input.insertText", buildJsonObject { put("text", text) })
		frame()
	}

	/**
	 * Clicks like a user, with the mouse: unlike [click], no script is on the stack, so the microtasks of a listener run before the default action of the
	 * event, such as the reset of a form.
	 */
	fun mouseClick(selector: String) {
		val center = "(() => { const e = document.querySelector(${quote(selector)}); e.scrollIntoView({ block: 'center' }); " +
			"const r = e.getBoundingClientRect(); return [r.x + r.width / 2, r.y + r.height / 2] })()"
		val (x, y) = (eval(center) as JsonArray).map { it.jsonPrimitive.double }
		for (type in listOf("mousePressed", "mouseReleased")) send("Input.dispatchMouseEvent", buildJsonObject {
			put("type", type)
			put("x", x)
			put("y", y)
			put("button", "left")
			put("clickCount", 1)
		})
		frame()
	}

	/** Types [text] into the focused control, like a user: the browser fires the `input` events. */
	fun type(selector: String, text: String) {
		eval("(() => { const element = document.querySelector(${quote(selector)}); element.focus(); element.select() })()")
		send("Input.insertText", buildJsonObject { put("text", text) })
		frame()
	}

	private fun JsonElement.stringOrNull() = if (this == JsonNull) null else (this as JsonPrimitive).content

	override fun close() {
		send("Page.close")
		socket.abort()
	}
}

/** A string as a JavaScript literal. */
fun quote(text: String) = JsonPrimitive(text).toString()
