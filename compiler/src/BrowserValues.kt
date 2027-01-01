package io.github.ayfri.lithe.compiler

/**
 * The declarations of the script that follow a value of the page, `val width by window.innerWidth()`. Static rendering has no page, so its output declares
 * a state holding the stand-in of the value instead. `document.activeElement()` and `fullscreenElement()` have none, because element types don't exist on
 * the JVM, so they are browser code like the rest.
 */
internal object BrowserValues {
	val STAND_INS = mapOf(
		"window.innerWidth" to "0", "window.innerHeight" to "0", "window.scrollX" to "0.0", "window.scrollY" to "0.0",
		"document.hidden" to "false", "document.body.clientWidth" to "0", "document.body.clientHeight" to "0", "window.route" to "\"/\"",
	)

	/** The values kept outside of the page, whose second argument is their default, with the function static rendering calls instead. */
	val KEPT = mapOf(
		"window.query" to "requestQuery", "document.cookie" to "requestCookie",
		"localStorage.item" to "state", "sessionStorage.item" to "state",
	)

	/** The values that take a source as argument, a router package, which the stand-in doesn't read. */
	private val WITH_ARGUMENTS = setOf("window.route")

	/** The globals have to be the browser's, a file may declare its own `window`. */
	private val GLOBALS = mapOf(
		"window" to "web.window.window", "document" to "web.dom.document", "localStorage" to "web.storage.localStorage",
		"sessionStorage" to "web.storage.sessionStorage",
	)

	private const val PATH = "(?:window|document|localStorage|sessionStorage)(?:\\s*\\.\\s*\\w+)+"
	private val DECLARATION = Regex("^((?:(?:private|internal)\\s+)?(?:val|var)\\s+[A-Za-z_]\\w*\\s*(?::[^=\\n]+?)?\\s+by\\s+)($PATH)\\s*(<[^()]*>)?\\s*(?=\\()")
	private val COMMENT = Regex("\\s*(?://.*|/\\*(?:(?!\\*/).)*\\*/\\s*)?")
	private val STORAGE = Regex("(?<=\\sby\\s{1,9})(?:local|session)Storage\\b")

	/** A declaration that follows the value [path]: [head] ends with its `by`, and [types] and [arguments] are the ones of the call, parentheses aside. */
	private class Followed(val head: String, val path: String, val types: String, val arguments: String)

	private fun read(declaration: String): Followed? {
		val match = DECLARATION.find(declaration) ?: return null
		val open = match.range.last + 1
		val close = scanner(declaration).closing(open)
		if (close < 0 || !COMMENT.matches(declaration.substring(close + 1))) return null
		val (head, path, types) = match.destructured
		return Followed(head, path.filterNot(Char::isWhitespace), types, declaration.substring(open + 1, close))
	}

	/** On code of its own, whose errors the scan of the file already told. */
	private fun scanner(code: String) = KotlinScanner(code, Diagnostics(LitheSource("", code)))

	/** The second argument, with or without its name. */
	private fun default(arguments: String): String? {
		val parts = scanner(arguments).splitTopLevel(Span(0, arguments.length), ',').map { arguments.substring(it.start, it.end).trim() }
		return (parts.firstOrNull { NAMED_DEFAULT.containsMatchIn(it) } ?: parts.getOrNull(1))?.replace(NAMED_DEFAULT, "")
	}

	private val NAMED_DEFAULT = Regex("^default\\s*=\\s*")

	/** The declaration static rendering writes for [statement], or null when it doesn't follow a value of the page. */
	fun standIn(statement: Statement, imports: Set<String>): String? {
		val followed = read(statement.declaration.trim()) ?: return null
		if (GLOBALS.getValue(followed.path.substringBefore('.')) !in imports) return null
		val kept = KEPT[followed.path]
		if (kept == "state") return default(followed.arguments)?.let { "${followed.head}state${followed.types}($it)" }
		if (kept != null) return "${followed.head}$kept${followed.types}(${followed.arguments})"
		if (followed.arguments.isNotBlank() && followed.path !in WITH_ARGUMENTS) return null
		return STAND_INS[followed.path]?.let { "${followed.head}state($it)" }
	}

	/** The code of the default of the value [declaration] keeps outside of the page, which tells its type, null when it keeps none. */
	fun keptDefault(declaration: String): String? = read(declaration)?.takeIf { it.path in KEPT }?.let { default(it.arguments) }

	/** [code] of a declaration, where reading a storage the browser refuses gives none: reading `localStorage` itself throws there. */
	fun guarded(code: String): String =
		if (read(stripPrefix(code).trim())?.path?.endsWith("Storage.item") != true) code else STORAGE.replace(code) { "safeStorage { ${it.value} }" }
}
