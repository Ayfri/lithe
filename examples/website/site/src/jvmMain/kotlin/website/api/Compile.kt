package website.api

import com.varabyte.kobweb.api.Api
import com.varabyte.kobweb.api.ApiContext
import com.varabyte.kobweb.api.http.HttpMethod
import com.varabyte.kobweb.api.http.bodyOf
import com.varabyte.kobweb.api.http.text
import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.compile
import kotlinx.serialization.json.Json
import website.model.CompileRequest
import website.model.CompileResponse
import website.model.Problem
import kotlin.time.measureTimedValue

/** The largest file the playground compiles, about ten times the largest component of the repository. */
private const val MAX_SOURCE = 100_000

/** Answers with [value] as JSON, for the routes of the site, which Kobweb names after their function: `compile` is `/api/compile`. */
internal inline fun <reified T> ApiContext.respond(value: T) {
	res.body = bodyOf(Json.encodeToString(value), "application/json")
}

/** `POST /api/compile`: compiles the `.lithe` file of the playground with the compiler the build uses, as `src/App.lithe`. */
@Api
suspend fun compile(ctx: ApiContext) {
	if (ctx.req.method != HttpMethod.POST) {
		ctx.res.status = 405
		return
	}
	val request = Json.decodeFromString<CompileRequest>(ctx.req.body?.text().orEmpty())
	if (request.source.length > MAX_SOURCE) {
		ctx.res.status = 413
		return
	}
	val source = LitheSource("src/App.lithe", request.source)
	val (result, time) = measureTimedValue { compile(source, CompileOptions(module = "playground")) }
	val problems = result.diagnostics.map {
		val position = source.position(it.span.start)
		Problem(it.span.start, it.span.end, position.line, position.column, it.message, it.warning)
	}
	val component = result.component
	ctx.respond(CompileResponse(component?.js, component?.jvm, component?.css, problems, time.inWholeMicroseconds / 1000.0))
}
