package io.github.ayfri.lithe.compiler.editor

/** The globals of the page a script imports, with the browser interface of each. */
private val GLOBALS = mapOf(
	"web.dom.document" to "Document", "web.window.window" to "Window", "web.storage.localStorage" to "Storage",
	"web.storage.sessionStorage" to "Storage", "web.navigator.navigator" to "Navigator", "web.history.history" to "History",
	"web.location.location" to "Location",
)

private val MEMBER_ACCESS = Regex("(?<![\\w.])([A-Za-z_]\\w*)\\s*\\??\\.\\s*$")
private val WRITTEN_TYPE = Regex("^\\s*:\\s*(?:[a-z]\\w*\\.)*([A-Z]\\w*)")
private val INITIAL_VALUE = Regex("^\\s*(?:=|by\\s+state\\s*\\()\\s*(listOf\\([^()\\n]*\\)|\"[^\"\\n]*\"|'[^'\\n]*'|[\\w.-]+)\\s*\\)?\\s*(?://.*)?(?:\\n|;|$)")

/**
 * The simple name of the type of the value a member written at [memberStart] is read on, when the file tells it: a global of the page, the `it` of a
 * listener, or a declaration whose type is written or whose value is a literal. The other types are the Kotlin compiler's to know.
 */
internal fun receiverType(index: FileIndex, memberStart: Int): String? {
	val content = index.file.content
	val receiver = MEMBER_ACCESS.find(content.substring(0, memberStart))?.groups?.get(1) ?: return null
	val name = receiver.value
	if (name == "it") return listenerOfIt(index, receiver.range.first)?.type?.substringAfterLast('.')?.substringBefore('<')
	val occurrence = index.at(receiver.range.first).firstOrNull() ?: return name.takeIf { it == "console" }
	val declaration = index.declaration(occurrence.symbol, index.project) ?: return null
	if (declaration.kind == SymbolKind.Import) return imported(index.file.source, declaration.text)?.let(GLOBALS::get)
	val after = declaration.file.content.substring(declaration.name.end)
	return WRITTEN_TYPE.find(after)?.groupValues?.get(1)
		?: INITIAL_VALUE.find(after)?.let { literalType(it.groupValues[1])?.substringBefore('<') }
}

/**
 * Whether the build declares a member or an extension called [name]: a function anywhere, or a property of a `.kt` file. The variables of a script are
 * read on their own.
 */
internal fun declaredByProject(index: FileIndex, name: String): Boolean {
	val receiver = "(?:<[^>\\n]*>\\s*)?(?:[\\w.<>?]+\\.)?$name\\b"
	val kotlin = index.project.kotlin.map { it.file.content }
	return kotlin.any(Regex("\\b(?:fun|val|var)\\s+$receiver")::containsMatchIn) || Regex("\\bfun\\s+$receiver").containsMatchIn(index.file.content)
}
