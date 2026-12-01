package website.api

import kotlinx.serialization.json.Json
import website.model.PRESETS
import java.io.File

/**
 * Writes what the site reads from its documentation and its examples as files, under the folder it is given (`public/` of the site): `docs.json` for the
 * search, which runs in the browser, `api/figures` and `api/tips`, the answers of the routes of the same names, and `generated/<name>.json`, the answer
 * of `/api/compile` for each preset of the playground. A static site then serves them without a server, but for the compile of an edited file.
 */
fun main(args: Array<String>) {
	val output = File(args.single())
	output.resolve("api").mkdirs()
	output.resolve("generated").mkdirs()
	output.resolve("docs.json").writeText(Json.encodeToString(Documentation.index))
	output.resolve("api/figures").writeText(Json.encodeToString(Documentation.figures))
	output.resolve("api/tips").writeText(Json.encodeToString(Documentation.tips))
	for (preset in PRESETS) {
		/** The time of this compile means nothing to the page, and zero keeps the file the same from one build to the next. */
		val response = compileResponse(playgroundFile(preset.source)).copy(millis = 0.0, precompiled = true)
		output.resolve("generated/${preset.name}.json").writeText(Json.encodeToString(response))
	}
}
