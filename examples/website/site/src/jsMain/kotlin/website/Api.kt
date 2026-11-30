package website

import io.github.ayfri.lithe.kobweb.apiData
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
import website.model.SearchHit
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.startCoroutine
import kotlin.coroutines.suspendCoroutine

/** Waits [millis] milliseconds without blocking the page. */
suspend fun pause(millis: Int) = suspendCoroutine { continuation -> setTimeout({ continuation.resume(Unit) }, millis) }

/**
 * The sections of the documentation that hold the words of [query], once it stays the same for a moment: an `@await` runs this again for each key, and
 * a run whose query is no longer [latest] after the pause asks nothing, since the `@await` drops its result anyway.
 */
suspend fun searchDocs(query: String, latest: () -> String): List<SearchHit> {
	if (query.isBlank()) return emptyList()
	pause(140)
	if (latest() != query) return emptyList()
	return apiData("search?q=${percentEncode(query.trim())}")
}

/**
 * Starts [block] without waiting for it, from code that can't suspend, like an effect or an event handler, with the coroutine support of the standard
 * library alone. What it throws is reported in the console, so it catches what it expects itself.
 */
fun launch(block: suspend () -> Unit) = block.startCoroutine(Continuation(EmptyCoroutineContext) { it.getOrThrow() })

/** Posts [source] to the playground route [route] of the server, and returns the status and the text of the answer. */
private suspend fun post(route: String, source: String): Pair<Int, String> {
	val init = unsafeJso<RequestInit> {
		method = RequestMethod.POST
		body = BodyInit(Json.encodeToString(CompileRequest(source)))
	}
	return fetch("/api/$route", init).use { response -> response.value.status.toInt() to if (response.value.ok) response.value.text() else "" }
}

/** The compiler of the server run on [source], after the same pause as [searchDocs]. */
suspend fun compileSource(source: String, latest: () -> String): CompileResponse? {
	pause(260)
	if (latest() != source) return null
	val (status, text) = post("compile", source)
	check(status == 200) { "The compiler answered $status." }
	return Json.decodeFromString<CompileResponse>(text)
}

/** [source] built by the server into a script the browser runs, see `/api/build`. */
suspend fun buildSource(source: String): BuildResponse {
	val (status, text) = post("build", source)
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
