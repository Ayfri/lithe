package website.api

import com.varabyte.kobweb.api.Api
import com.varabyte.kobweb.api.ApiContext
import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.compile
import website.model.BuildResponse
import kotlin.time.measureTimedValue

/**
 * `POST /api/build`: builds the `.lithe` file of the playground into a script the browser runs, see [PlaygroundBuild]. It answers 503 when the server has
 * no compiler folder, and 429 while another build runs. A build holds its request thread, and only one runs at a time.
 */
@Api
suspend fun build(ctx: ApiContext) {
	val source = ctx.playgroundSource() ?: return
	if (!PlaygroundBuild.available) {
		ctx.res.status = 503
		return
	}
	val (response, time) = measureTimedValue { build(source) }
	if (response == null) {
		ctx.res.status = 429
		return
	}
	ctx.respond(response.copy(millis = time.inWholeMicroseconds / 1000.0))
}

private fun build(source: LitheSource): BuildResponse? {
	val result = compile(source, CompileOptions(module = "playground", sourceMaps = true))
	val problems = result.problems(source)
	val component = result.component ?: return BuildResponse(null, null, problems, 0.0)
	val output = PlaygroundBuild.build(source, component.js, component.jsMap!!) ?: return null
	return BuildResponse(output.script, component.css, problems + output.problems, 0.0)
}
