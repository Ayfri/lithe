package website

import com.varabyte.kobweb.core.AppGlobals
import com.varabyte.kobweb.navigation.BasePath
import js.objects.unsafeJso
import kotlinx.serialization.json.Json
import web.http.BodyInit
import web.http.POST
import web.http.RequestInit
import web.http.RequestMethod
import web.http.fetch
import web.http.text
import web.timers.setTimeout
import website.model.BuildResponse
import website.model.CompileRequest
import website.model.CompileResponse
import website.model.DocSection
import website.model.PRESETS
import website.model.SearchHit
import website.model.search
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.startCoroutine
import kotlin.coroutines.suspendCoroutine

/** Waits [millis] milliseconds without blocking the page. */
suspend fun pause(millis: Int) = suspendCoroutine { continuation -> setTimeout({ continuation.resume(Unit) }, millis) }

private var docSections: List<DocSection>? = null

/** `/docs.json`, a file of the site that the first search reads and the next ones find here. */
private suspend fun docSections(): List<DocSection> = docSections ?: fetch(BasePath.prependTo("/docs.json")).use { response ->
	check(response.value.ok) { "The index of the documentation answered ${response.value.status}." }
	Json.decodeFromString<List<DocSection>>(response.value.text())
}.also { docSections = it }

/**
 * The sections of the documentation that hold the words of [query], once it stays the same for a moment: an `@await` runs this again for each key, and
 * a run whose query is no longer [latest] after the pause asks nothing, since the `@await` drops its result anyway. The search runs in the browser, on
 * an index the site holds as a file, so it needs no server.
 */
suspend fun searchDocs(query: String, latest: () -> String): List<SearchHit> {
	if (query.isBlank()) return emptyList()
	pause(140)
	if (latest() != query) return emptyList()
	return search(docSections(), query)
}

/**
 * Starts [block] without waiting for it, from code that can't suspend, like an effect or an event handler, with the coroutine support of the standard
 * library alone. What it throws is reported in the console, so it catches what it expects itself.
 */
fun launch(block: suspend () -> Unit) = block.startCoroutine(Continuation(EmptyCoroutineContext) { it.getOrThrow() })

/**
 * Posts [source] to the playground route [route] of the server, and returns the status and the text of the answer. The server is the one of the global
 * `playgroundApiUrl`, or the site itself without it. The body goes as plain text, which a request to another origin sends without a preflight.
 */
private suspend fun post(route: String, source: String): Pair<Int, String> {
	val init = unsafeJso<RequestInit> {
		method = RequestMethod.POST
		body = BodyInit(Json.encodeToString(CompileRequest(source)))
	}
	val server = AppGlobals["playgroundApiUrl"].orEmpty().trimEnd('/')
	return fetch("$server/api/$route", init).use { response -> response.value.status.toInt() to if (response.value.ok) response.value.text() else "" }
}

private val presetOutputs = HashMap<String, CompileResponse>()

/**
 * What the compiler wrote for [source] when it is a preset, from the file `/generated/<name>.json` the build of the site wrote, or null for any other file.
 * It answers for a site without a server, and reads the same as the route would give.
 */
suspend fun precompiled(source: String): CompileResponse? {
	val preset = PRESETS.firstOrNull { it.source == source } ?: return null
	return presetOutputs.getOrPut(preset.name) {
		fetch(BasePath.prependTo("/generated/${preset.name}.json")).use { response ->
			check(response.value.ok) { "The generated code of ${preset.name} answered ${response.value.status}." }
			Json.decodeFromString<CompileResponse>(response.value.text())
		}
	}
}

/**
 * The compiler of the server run on [source], after the same pause as [searchDocs]. When the server doesn't answer, a preset gets its [precompiled] output,
 * and any other file the error: it needs the server.
 */
suspend fun compileSource(source: String, latest: () -> String): CompileResponse? {
	pause(260)
	if (latest() != source) return null
	return try {
		val (status, text) = post("compile", source)
		check(status != 404) { "This site has no server to compile on." }
		check(status == 200) { "The compiler answered $status." }
		Json.decodeFromString<CompileResponse>(text)
	} catch (error: Throwable) {
		precompiled(source) ?: throw error
	}
}

/** [source] built by the server into a script the browser runs, see `/api/build`. */
suspend fun buildSource(source: String): BuildResponse {
	val (status, text) = post("build", source)
	check(status != 404) { "This site has no server to build on." }
	check(status != 429) { "The server is building another file, run again in a moment." }
	check(status != 503) { "This server has no Kotlin compiler to build with." }
	check(status == 200) { "The build answered $status." }
	return Json.decodeFromString<BuildResponse>(text)
}

/** [text] as the value of a query parameter: UTF-8, with every byte but letters, digits and `-_.~` written `%XX`. */
fun percentEncode(text: String): String = buildString {
	for (byte in text.encodeToByteArray()) {
		val char = (byte.toInt() and 0xFF).toChar()
		if (char.isLetterOrDigit() && char.code < 128 || char in "-_.~") append(char)
		else append('%').append((byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0'))
	}
}
