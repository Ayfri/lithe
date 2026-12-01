package website.api

import kotlinx.serialization.json.Json
import java.io.File

/**
 * Writes what the site reads from its documentation as files, under the folder it is given (`public/` of the site): `docs.json` for the search, which runs
 * in the browser, and `api/figures` and `api/tips`, the answers of the routes of the same names, so a static site serves them without a server.
 */
fun main(args: Array<String>) {
	val output = File(args.single())
	output.resolve("api").mkdirs()
	output.resolve("docs.json").writeText(Json.encodeToString(Documentation.index))
	output.resolve("api/figures").writeText(Json.encodeToString(Documentation.figures))
	output.resolve("api/tips").writeText(Json.encodeToString(Documentation.tips))
}
