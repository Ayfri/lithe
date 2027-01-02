package io.github.ayfri.lithe.ktor

import io.github.ayfri.lithe.IslandProps
import io.github.ayfri.lithe.PageRequest
import io.github.ayfri.lithe.ServerPage
import io.github.ayfri.lithe.SiteComponents
import io.github.ayfri.lithe.Ui
import io.github.ayfri.lithe.renderPage
import io.ktor.http.ContentType
import io.ktor.http.CookieEncoding
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodeURLParameter
import io.ktor.http.withCharset
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.log
import io.ktor.server.http.content.suppressCompression
import io.ktor.server.request.path
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.util.AttributeKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.ServiceLoader

/** The settings of [Lithe]. */
class LitheConfig {
	/** The resource of the page every route renders into: `{{lithe.app}}` marks where the body goes, and the end of its `<head>` gets the head blocks. */
	var template = "index.html"

	/** The path the stylesheet and the client are served under. */
	var path = "/lithe"

	/**
	 * Whether the browser loads the page of a link once the pointer rests on it, which makes the click feel instant. The links with `download` or
	 * `rel="nofollow"` are left out, which one that changes something on a `GET`, like `/logout`, needs. Chrome and Edge do it, without JavaScript, and a
	 * browser without speculation rules loads the page at the click.
	 */
	var preloadLinks = false
}

/**
 * Serves the pages [respondLithe] renders, from the components the Gradle plugin `io.github.ayfri.lithe` compiles and the client it bundles. The
 * stylesheet and the client are served under [LitheConfig.path] with a name that changes with their content, so the browser keeps them for good.
 *
 * ```kotlin
 * install(Lithe) { template = "index.html" }
 * routing {
 * 	get("/") { call.respondLithe { Home() } }
 * }
 * ```
 */
val Lithe = createApplicationPlugin("Lithe", ::LitheConfig) {
	/**
	 * The loader of the application, which in development mode is the one Ktor makes again on each reload: the environment keeps the first one, whose
	 * components would stay those of the start.
	 */
	val loader = Thread.currentThread().contextClassLoader
	val components = ServiceLoader.load(SiteComponents::class.java, loader).firstOrNull()
		?: error("No Lithe components on the classpath: the Gradle plugin `io.github.ayfri.lithe` compiles the .lithe files of commonMain to them")
	val template = loader.getResource(pluginConfig.template.removePrefix("/"))?.readText()
		?: error("The template `${pluginConfig.template}` isn't a resource of the server")
	/** From the root of the site, since a page at `/blog/a` would look a relative link up under `/blog`. Empty for the root itself. */
	val path = "/${pluginConfig.path.trim('/')}".trimEnd('/')
	val stylesheet = components.stylesheet.encodeToByteArray().takeIf { it.isNotEmpty() }?.let { Asset(it, path, "css", ContentType.Text.CSS) }
	val client = loader.getResource(CLIENT)?.readBytes()?.let { Asset(it, path, "mjs", ContentType.Text.JavaScript) }
	val development = application.developmentMode
	/** Tells a page which instance of the application served it, so it reloads once Ktor reloads the application. */
	val instance = "${System.nanoTime()}"
	val reload = if (development) "<script type=\"module\">${RELOAD.replace("{path}", path).replace("{instance}", instance)}</script>\n" else ""
	val scripts = (if (pluginConfig.preloadLinks) "<script type=\"speculationrules\">$PRELOAD</script>\n" else "") + reload
	application.attributes.put(SITE, Site(components.islands, template, stylesheet, client, scripts))
	application.routing {
		for (asset in listOfNotNull(stylesheet, client)) get(asset.url) {
			call.response.header(HttpHeaders.CacheControl, "public, max-age=31536000, immutable")
			call.respondBytes(asset.bytes, asset.type)
		}
		if (development) {
			get("$path/instance") { call.respondText(instance) }
			/** The modules of a client the Gradle plugin took from the development link, which its `app.mjs` imports, read again on each request. */
			get("$path/dev/{module}") {
				/** A bare file name: the parameter is decoded, so `..%2F` would otherwise read any resource of the class path. */
				val name = call.parameters["module"]?.takeIf { MODULE.matches(it) } ?: return@get call.respond(HttpStatusCode.NotFound)
				val module = loader.getResource("lithe/dev/$name")?.readBytes() ?: return@get call.respond(HttpStatusCode.NotFound)
				call.response.header(HttpHeaders.CacheControl, "no-cache")
				call.respondBytes(module, ContentType.Text.JavaScript)
			}
		}
	}
}

/**
 * Answers with the page [content] renders into the template of [Lithe], rendered on each request. The page links the stylesheet of the components, and the
 * client only when it holds an island, a component that needs the browser: a page where nothing can change ships no JavaScript.
 *
 * Server data is plain Kotlin in the route, given to the components as props: `call.respondLithe { Post(post = post) }`.
 *
 * An `@await` without `@pending` holds the page until its value is there. One with a `@pending` lets it leave, and its content follows in the same answer.
 */
suspend fun ApplicationCall.respondLithe(status: HttpStatusCode = HttpStatusCode.OK, content: context(Ui) ServerPage.() -> Unit) {
	val site = application.attributes.getOrNull(SITE) ?: error("Lithe isn't installed: `install(Lithe)` comes before the routes that answer with a page")
	/** A render blocks while an `@await` waits for its value, so it runs on a thread made for blocking, not on the ones that serve requests. */
	val page = withContext(Dispatchers.IO) {
		renderPage(site.islands, pageRequest(), { application.log.error("A part of ${request.path()} failed after the page was sent", it) }, content)
	}
	val client = site.client?.let { "<script type=\"module\" src=\"${it.url}\"></script>\n" }.orEmpty()
	val linked = page.hasIslands
	val links = site.stylesheet?.let { "<link rel=\"stylesheet\" href=\"${it.url}\">\n" }.orEmpty() + (if (linked) client else "") + site.scripts
	val html = page.document(site.template, links)
	val type = ContentType.Text.Html.withCharset(Charsets.UTF_8)
	if (page.isComplete) return respondText(html, type, status)
	/** Nginx and the compression of Ktor keep an answer until it is whole otherwise. */
	response.header("X-Accel-Buffering", "no")
	suppressCompression()
	respondTextWriter(type, status) {
		withContext(Dispatchers.IO) {
			val end = html.lastIndexOf("</body>").let { if (it < 0) html.length else it }
			write(html, 0, end)
			flush()
			for (part in page.later) {
				write(part)
				flush()
			}
			/** The first island may come in a part. */
			if (!linked && page.hasIslands) write(client)
			write(html, end, html.length - end)
		}
	}
}

/** Names and values are encoded in a cookie like `document.cookie` of the runtime writes them. One that holds a stray `%` throws and counts as none. */
private fun ApplicationCall.pageRequest() = PageRequest(
	query = { request.queryParameters[it] },
	cookie = { runCatching { request.cookies[it.encodeURLParameter(), CookieEncoding.URI_ENCODING] }.getOrNull() },
)

/** The name of a module of the development link, `kotlin-kotlin-stdlib.mjs` for instance. */
private val MODULE = Regex("[\\w-][\\w.-]*\\.mjs")

/** Where the Gradle plugin puts the bundled client among the resources of the server. */
private const val CLIENT = "lithe/app.mjs"

/**
 * The script of a page in development mode. Ktor reloads the application on the request that follows a change of its classes or resources, so the page
 * asks which instance answers, which also triggers that reload, and reloads itself once a new one answers twice in a row: a build writes its classes
 * and resources over a few seconds, and Ktor reloads at the first of them.
 */
private const val RELOAD = """let seen = "{instance}";
setInterval(async () => {
	const next = await fetch("{path}/instance").then((response) => (response.ok ? response.text() : seen), () => seen);
	if (next !== "{instance}" && next === seen) location.reload();
	seen = next;
}, 500);"""

/** `moderate` waits for the pointer to rest on a link for 200 ms, or for it to be pressed. */
private const val PRELOAD =
	"""{"prefetch":[{"where":{"and":[{"href_matches":"/*"},{"not":{"selector_matches":"[download],[rel~=nofollow]"}}]},"eagerness":"moderate"}]}"""

private val SITE = AttributeKey<Site>("Lithe")

private class Site(
	val islands: Map<String, (IslandProps) -> Unit>,
	val template: String,
	val stylesheet: Asset?,
	val client: Asset?,
	/** The [PRELOAD] rules and the [RELOAD] script, the ones that apply. */
	val scripts: String,
)

/** A file served at [url], named after a hash of its [bytes]. */
private class Asset(val bytes: ByteArray, path: String, extension: String, val type: ContentType) {
	val url = "$path/app.${MessageDigest.getInstance("SHA-256").digest(bytes).toHexString().take(12)}.$extension"
}
