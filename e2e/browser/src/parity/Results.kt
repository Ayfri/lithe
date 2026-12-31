package parity

import io.github.ayfri.lithe.joinStyles
import io.github.ayfri.lithe.matchRoute
import io.github.ayfri.lithe.spaced

/** The blanks of Unicode and of CSS, and what only looks like one. */
private val BLANKS = listOf(
	" ", "\t", "\n", "\u000B", "\u000C", "\r", "\u001C", "\u001F", "\u0085", "\u00A0", "\u1680", "\u2000", "\u2007", "\u2028", "\u2029", "\u202F",
	"\u205F", "\u3000", "\u200B", "\uFEFF",
)

private val STYLES = listOf("", ";", " ; ", ";;;", "a: b;", "  a: b ;; ", "a: b ;", "a:1; b:2", "; a:1")

private val PATHS = listOf(
	"%C3%A9", "%c3%a9", "%F0%9F%98%80", "100%", "%", "%2", "%zz", "%+1", "%-1", "% 1", "%C3", "%C3a", "%C3%41", "%E2%82", "%E2%82%41", "%ED%A0%80",
	"%ED%BF%BF", "%ED%A0", "%F4%90%80%80", "%C0%AF", "%E0%80%80", "%F0%80%80", "%80%80", "%FF%FE", "%F5%80%80%80", "%EF%BB%BFa", "a%00b", "a%2Fb", "%25%32",
	"%20", "a+b", "é%C3é",
)

/** Pattern and path, for the empty segments and the rest of a path. */
private val ROUTES = listOf(
	"/:a/:b" to "//x//y//", "/docs/*" to "/docs//a///b%20/", "/docs/*" to "/docs/", "/*" to "", "//" to "/", ":x" to "y", "/:a" to "//",
	"/à-propos" to "/%C3%A0-propos", "/a%20b" to "/a%20b", "/*" to "/%C3/%A9",
)

/** Code units in hex: what HTML would rewrite or hide, a `\r` or a blank, stays visible. */
private fun codes(text: String?): String = text?.map { it.code.toString(16) }?.joinToString(" ") ?: "null"

/** What the runtime makes of each case, one line each. The server renders them on the JVM and the page computes them again in the browser. */
fun results(): String = buildString {
	for ((index, blank) in BLANKS.withIndex()) {
		appendLine("words $index: ${codes(spaced("${blank}a$blank${blank}b$blank"))}")
		appendLine("declarations $index: ${codes(joinStyles("${blank}c:d;$blank"))}")
	}
	appendLine("words of entries: ${codes(spaced("a", null, "", "  ", "b"))}")
	for ((index, style) in STYLES.withIndex()) appendLine("style $index: ${codes(joinStyles(style))}")
	appendLine("joined styles: ${codes(joinStyles("a:1;", null, "", " ", "b:2"))}")
	for ((index, path) in PATHS.withIndex()) appendLine("path $index $path: ${codes(matchRoute("/:v", "/$path")?.get("v"))}")
	for ((index, route) in ROUTES.withIndex()) {
		val values = matchRoute(route.first, route.second)
		val found = if (values == null) "null" else listOf("a", "b", "x", "*").joinToString("|") { codes(values[it]) }
		appendLine("route $index: $found")
	}
}
