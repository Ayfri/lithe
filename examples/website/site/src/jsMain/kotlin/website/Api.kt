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
import website.model.CompileRequest
import website.model.CompileResponse
import website.model.SearchHit
import kotlin.coroutines.resume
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

/** The compiler of the server run on [source], after the same pause as [searchDocs]. */
suspend fun compileSource(source: String, latest: () -> String): CompileResponse? {
	pause(260)
	if (latest() != source) return null
	val init = unsafeJso<RequestInit> {
		method = RequestMethod.POST
		body = BodyInit(Json.encodeToString(CompileRequest(source)))
	}
	val text = fetch("/api/compile", init).use { response ->
		check(response.value.ok) { "The compiler answered ${response.value.status}." }
		response.value.text()
	}
	return Json.decodeFromString<CompileResponse>(text)
}

/** [text] as the value of a query parameter: UTF-8, with every byte but letters, digits and `-_.~` written `%XX`. */
fun percentEncode(text: String): String = buildString {
	for (byte in text.encodeToByteArray()) {
		val char = (byte.toInt() and 0xFF).toChar()
		if (char.isLetterOrDigit() && char.code < 128 || char in "-_.~") append(char)
		else append('%').append((byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0'))
	}
}
