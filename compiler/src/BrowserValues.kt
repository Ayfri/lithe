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

	/** The values that take a source as argument, a router package, which the stand-in doesn't read. */
	private val WITH_ARGUMENTS = setOf("window.route")

	/** The globals have to be the browser's, a file may declare its own `window`. */
	private val GLOBALS = mapOf("window" to "web.window.window", "document" to "web.dom.document")

	private val DECLARATION = Regex(
		"^((?:(?:private|internal)\\s+)?(?:val|var)\\s+[A-Za-z_]\\w*\\s*(?::\\s*[\\w.]+)?\\s+by\\s+)" +
			"((?:window|document)(?:\\s*\\.\\s*\\w+)+)\\s*\\(([^()]*)\\)\\s*(?://.*|/\\*(?:(?!\\*/).)*\\*/\\s*)?$",
	)

	/** The declaration static rendering writes for [statement], or null when it doesn't follow a value of the page. */
	fun standIn(statement: Statement, imports: Set<String>): String? {
		val (declaration, value, arguments) = DECLARATION.find(statement.declaration.trim())?.destructured ?: return null
		val path = value.filterNot(Char::isWhitespace)
		if (arguments.isNotBlank() && path !in WITH_ARGUMENTS) return null
		if (GLOBALS.getValue(path.substringBefore('.')) !in imports) return null
		return STAND_INS[path]?.let { "${declaration}state($it)" }
	}
}
