package io.github.ayfri.lithe.kobweb

import com.varabyte.kobweb.core.AppGlobals
import com.varabyte.kobweb.core.isExporting
import com.varabyte.kobweb.navigation.BasePath
import kotlinx.browser.document
import kotlinx.serialization.KSerializer
import kotlinx.serialization.serializer
import web.http.GET
import web.http.RequestMethod
import web.http.fetch
import web.http.text
import web.xhr.XMLHttpRequest

/**
 * The value the `@Api` route [route] of the site gives, decoded from JSON, for an `@await` of a page: `@await (val docs = apiData<Docs>("docs")) { }`.
 * While `kobweb export` writes the page, the JSON is also written in its head, and the first load of that HTML reads it from there: a static site, which
 * has no server, shows the data of the export. A later call asks the server again. The request is not `window.api` of Kobweb 0.25.1, whose `RequestInit`
 * gives `cache` as `null` with Kotlin 2.4, which `fetch` refuses.
 *
 * ```html
 * <script kotlin>
 * 	import io.github.ayfri.lithe.kobweb.apiData
 * </script>
 *
 * @await (val quote = apiData<Map<String, String>>("quote")) {
 * 	<blockquote>{quote.getValue("text")}</blockquote>
 * } @pending {
 * 	<p>Loading</p>
 * }
 * ```
 *
 * See [Data of API routes](https://lithe.ayfri.com/docs/sites/kobweb#data-of-api-routes).
 *
 * @param T the type the JSON decodes to.
 * @param route the name of the `@Api` route, `"quote"` for `/api/quote`.
 * @throws IllegalStateException when the route doesn't answer with a success status.
 */
suspend inline fun <reified T> apiData(route: String): T = apiData(route, serializer())

suspend fun <T> apiData(route: String, serializer: KSerializer<T>): T {
	val url = BasePath.prependTo("/api/${route.trimStart('/')}")
	val exporting = AppGlobals.isExporting
	val written = document.head?.querySelector("script[data-lithe-api=\"${route.replace("\"", "\\\"")}\"]")
	val text = when {
		exporting -> exportRequest(route, url)
		written != null -> {
			written.remove()
			written.textContent.orEmpty()
		}
		else -> fetch(url).use { response ->
			check(response.value.ok) { "The route `$route` answered ${response.value.status}." }
			response.value.text()
		}
	}
	if (exporting && written == null) {
		/** Without `<`, which only occurs in strings, so the text can't end the script that holds it. */
		val script = document.createElement("script")
		script.setAttribute("type", "application/json")
		script.setAttribute("data-lithe-api", route)
		script.textContent = text.replace("<", "\\u003c")
		document.head?.appendChild(script)
	}
	return settings.json.decodeFromString(serializer, text)
}

/**
 * The body of [url], read synchronously: Kobweb takes the snapshot of a page as soon as its `load` event fires, which a `fetch` doesn't hold back, so the
 * value is in the page by then only when nothing waits for it. Only the export does it, the browser of a visitor never blocks on a request.
 */
private fun exportRequest(route: String, url: String): String {
	val request = XMLHttpRequest()
	request.open(RequestMethod.GET, url, false)
	request.send()
	check(request.status in 200..299) { "The route `$route` answered ${request.status}." }
	return request.responseText
}
