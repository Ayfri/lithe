package website.api

import com.varabyte.kobweb.api.Api
import com.varabyte.kobweb.api.ApiContext
import com.varabyte.kobweb.api.http.HttpMethod
import com.varabyte.kobweb.api.http.bodyOf
import com.varabyte.kobweb.api.http.text
import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.CompileResult
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.compile
import kotlinx.serialization.json.Json
import website.model.CompileRequest
import website.model.CompileResponse
import website.model.Problem
import kotlin.time.measureTimedValue

/** The largest file the playground compiles, about ten times the largest component of the repository. */
private const val MAX_SOURCE = 100_000

/** Answers with [value] as JSON, for the routes of the site, which Kobweb names after their file: `Compile.kt` is `/api/compile`. */
internal inline fun <reified T> ApiContext.respond(value: T) {
	res.body = bodyOf(Json.encodeToString(value), "application/json")
}

/**
 * The `.lithe` file a playground route is posted, as `src/App.lithe`, or null with the status of the answer set when the request isn't one. Every answer
 * is open to any origin, so the playground of a site served as files can use this server. The page sends the file as plain text, which needs no preflight.
 */
internal suspend fun ApiContext.playgroundSource(): LitheSource? {
	res.headers.set("Access-Control-Allow-Origin", "*")
	if (req.method != HttpMethod.POST) {
		res.status = 405
		return null
	}
	val request = Json.decodeFromString<CompileRequest>(req.body?.text().orEmpty())
	if (request.source.length > MAX_SOURCE) {
		res.status = 413
		return null
	}
	return playgroundFile(request.source)
}

/** [text] as `src/App.lithe`, the file every route and example compiles as. */
internal fun playgroundFile(text: String) = LitheSource("src/App.lithe", text)

/** The diagnostics of the Lithe compiler, placed in [source]. */
internal fun CompileResult.problems(source: LitheSource) = diagnostics.map {
	val position = source.position(it.span.start)
	Problem(it.span.start, it.span.end, position.line, position.column, it.message, it.warning)
}

/** What the compiler writes for [source], the same for the route and for the files of the examples that `DocsIndex` writes. */
internal fun compileResponse(source: LitheSource): CompileResponse {
	val (result, time) = measureTimedValue { compile(source, CompileOptions(module = "playground")) }
	val component = result.component
	return CompileResponse(component?.js, component?.jvm, component?.css, result.problems(source), time.inWholeMicroseconds / 1000.0)
}

/** `POST /api/compile`: compiles the `.lithe` file of the playground with the compiler the build uses. */
@Api
suspend fun compile(ctx: ApiContext) {
	val source = ctx.playgroundSource() ?: return
	ctx.respond(compileResponse(source))
}
