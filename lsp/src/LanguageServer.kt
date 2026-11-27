package io.github.ayfri.lithe.lsp

import io.github.ayfri.lithe.compiler.Diagnostic
import io.github.ayfri.lithe.compiler.Span
import io.github.ayfri.lithe.compiler.compile
import io.github.ayfri.lithe.compiler.editor.Suggestion
import io.github.ayfri.lithe.compiler.editor.SuggestionKind
import io.github.ayfri.lithe.compiler.editor.TokenModifier
import io.github.ayfri.lithe.compiler.editor.TokenType
import io.github.ayfri.lithe.compiler.editor.complete
import io.github.ayfri.lithe.compiler.editor.definition
import io.github.ayfri.lithe.compiler.editor.hover
import io.github.ayfri.lithe.compiler.editor.tokens
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.nio.file.Path

private const val METHOD_NOT_FOUND = -32601
private const val INTERNAL_ERROR = -32603

/** The token types in the order of the legend, which several [TokenType] share a name of. `interface` colors components in some editors. */
private val LEGEND = (TokenType.entries.map { it.protocolName } + "interface").distinct()

/**
 * Reports the errors and warnings the build would report for each open `.lithe` file as it is typed, completes, goes to definitions, describes and colors
 * its markup. Kotlin code is only checked by the Kotlin compiler during a build.
 */
class LanguageServer(input: InputStream, output: OutputStream) {
	private val rpc = JsonRpc(input, output)

	/** The text of the open documents, by path, and the URI the editor names each with. */
	private val texts = HashMap<Path, String>()
	private val uris = HashMap<Path, String>()
	private val workspace = Workspace(texts)

	/** Whether the diagnostics of the open documents are out of date. */
	private var stale = false
	private var shutdown = false
	private var watches = false
	private var componentToken = TokenType.Component.protocolName

	/** Serves until `exit` or the end of the input, and returns the exit code the protocol asks for. */
	fun serve(): Int {
		while (true) {
			val message = rpc.read() ?: return 1
			val method = message["method"]?.jsonPrimitive?.content
			val id = message["id"]
			if (method == "exit") return if (shutdown) 0 else 1
			if (method != null) handle(method, id, message["params"] as? JsonObject ?: JsonObject(emptyMap()))
			/** While the user types, the changes arrive faster than they compile, so only the last text is checked. */
			if (stale && !rpc.pending) publish()
		}
	}

	private fun handle(method: String, id: JsonElement?, params: JsonObject) {
		try {
			if (id == null) notification(method, params)
			else {
				if (stale) publish()
				val result = request(method, params)
				if (result == null) respondError(id, METHOD_NOT_FOUND, "$method isn't supported")
				else rpc.write(buildJsonObject {
					message()
					put("id", id)
					put("result", result)
				})
			}
		} catch (failure: Exception) {
			failure.printStackTrace()
			if (id != null) respondError(id, INTERNAL_ERROR, failure.toString())
		}
	}

	private fun notification(method: String, params: JsonObject) {
		when (method) {
			"initialized" -> if (watches) watchFiles()
			"textDocument/didOpen" -> params.getValue("textDocument").jsonObject.let { open(it.string("uri"), it.string("text")) }
			"textDocument/didChange" -> {
				/** The server asks for the full text, so the last change holds it. */
				val text = params.getValue("contentChanges").jsonArray.last().jsonObject.string("text")
				open(params.document(), text)
			}
			"textDocument/didClose" -> {
				val path = path(params.document()) ?: return
				texts.remove(path)
				val uri = uris.remove(path) ?: return
				diagnostics(uri, emptyList())
				changed()
			}
			"textDocument/didSave", "workspace/didChangeWatchedFiles" -> changed()
		}
	}

	/** The result of a request, null for one the server doesn't know. */
	private fun request(method: String, params: JsonObject): JsonElement? = when (method) {
		"initialize" -> initialize(params)
		"shutdown" -> JsonNull.also { shutdown = true }
		"textDocument/completion" -> at(params) { file, positions, offset ->
			buildJsonArray { complete(file.index, file.project, offset).forEach { add(item(it, positions)) } }
		}
		"textDocument/definition" -> at(params) { file, _, offset ->
			val target = definition(file.index, file.project, offset) ?: return@at JsonNull
			/** A file is known by its path. */
			val path = Path.of(target.file.key)
			buildJsonObject {
				put("uri", uris[path] ?: path.toUri().toString())
				put("range", Positions(target.file.source).range(target.span))
			}
		}
		"textDocument/hover" -> at(params) { file, positions, offset ->
			val hover = hover(file.index, file.project, offset) ?: return@at JsonNull
			buildJsonObject {
				putJsonObject("contents") {
					put("kind", "markdown")
					put("value", hover.markdown)
				}
				put("range", positions.range(hover.span))
			}
		}
		"textDocument/semanticTokens/full" -> path(params.document())?.let { semanticTokens(workspace.analyze(it)) } ?: JsonNull
		else -> null
	}

	private fun initialize(params: JsonObject): JsonObject {
		val capabilities = params["capabilities"] as? JsonObject
		val workspaceCapabilities = capabilities?.get("workspace") as? JsonObject
		val watching = workspaceCapabilities?.get("didChangeWatchedFiles") as? JsonObject
		watches = watching?.get("dynamicRegistration")?.jsonPrimitive?.content == "true"
		val client = (params["clientInfo"] as? JsonObject)?.get("name")?.jsonPrimitive?.content.orEmpty()
		/**
		 * A component needs a color of its own, apart from HTML tags. IntelliJ IDEA paints a semantic token in one of its generic colors, where `interface`
		 * is the green one, and editors like VS Code paint `class` in turquoise.
		 */
		componentToken = if ("IntelliJ" in client || "JetBrains" in client) "interface" else TokenType.Component.protocolName
		return buildJsonObject {
			putJsonObject("capabilities") {
				putJsonObject("textDocumentSync") {
					put("openClose", true)
					/** The whole text at each change. */
					put("change", 1)
					put("save", true)
				}
				putJsonObject("completionProvider") { putJsonArray("triggerCharacters") { listOf("<", "@", " ", "/").forEach { add(it) } } }
				put("definitionProvider", true)
				put("hoverProvider", true)
				putJsonObject("semanticTokensProvider") {
					putJsonObject("legend") {
						putJsonArray("tokenTypes") { LEGEND.forEach { add(it) } }
						putJsonArray("tokenModifiers") { TokenModifier.entries.forEach { add(it.protocolName) } }
					}
					put("full", true)
				}
			}
			putJsonObject("serverInfo") { put("name", "lithe") }
		}
	}

	/** Asks the editor to tell when a source file changes outside of the open documents. */
	private fun watchFiles() = rpc.write(buildJsonObject {
		message()
		put("id", "watch")
		put("method", "client/registerCapability")
		putJsonObject("params") {
			putJsonArray("registrations") {
				addJsonObject {
					put("id", "lithe-files")
					put("method", "workspace/didChangeWatchedFiles")
					putJsonObject("registerOptions") {
						putJsonArray("watchers") {
							for (pattern in listOf("**/*.lithe", "**/*.kt", "**/module.yaml")) addJsonObject { put("globPattern", pattern) }
						}
					}
				}
			}
		}
	})

	private fun open(uri: String, text: String) {
		val path = path(uri) ?: return
		texts[path] = text
		uris[path] = uri
		changed()
	}

	/** A change of one file may change the diagnostics of the others, a prop of a component for the files that use it. */
	private fun changed() {
		workspace.changed()
		stale = true
	}

	private fun publish() {
		stale = false
		for ((path, uri) in uris) {
			if (!path.toString().endsWith(".lithe")) continue
			try {
				val file = workspace.analyze(path)
				diagnostics(uri, compile(file.source, file.options).diagnostics)
			} catch (failure: Exception) {
				/** The diagnostics of the last text that compiled stay until the next change. */
				failure.printStackTrace()
			}
		}
	}

	private fun diagnostics(uri: String, found: List<Diagnostic>) = rpc.write(buildJsonObject {
		message()
		put("method", "textDocument/publishDiagnostics")
		putJsonObject("params") {
			put("uri", uri)
			putJsonArray("diagnostics") {
				for (diagnostic in found) addJsonObject {
					val content = diagnostic.source.content
					/** A span can cover a whole element, only its first line is underlined. */
					val lineEnd = content.indexOf('\n', diagnostic.span.start).let { if (it < 0) content.length else it }
					put("range", Positions(diagnostic.source).range(Span(diagnostic.span.start, minOf(diagnostic.span.end, lineEnd))))
					put("severity", if (diagnostic.warning) 2 else 1)
					put("source", "lithe")
					put("message", diagnostic.message)
				}
			}
		}
	})

	private fun item(suggestion: Suggestion, positions: Positions) = buildJsonObject {
		put("label", suggestion.label)
		put("kind", kind(suggestion.kind))
		suggestion.detail?.let { put("detail", it) }
		/** What belongs to the workspace comes before what every file has. */
		put("sortText", "${suggestion.kind.ordinal.takeIf { suggestion.kind in WORKSPACE_FIRST } ?: 9}${suggestion.label}")
		if ("$0" in suggestion.insert) put("insertTextFormat", 2)
		putJsonObject("textEdit") {
			put("range", positions.range(suggestion.replace))
			put("newText", suggestion.insert)
		}
		suggestion.addImport?.let { line ->
			putJsonArray("additionalTextEdits") {
				addJsonObject {
					put("range", positions.range(Span(suggestion.importAt, suggestion.importAt)))
					put("newText", line)
				}
			}
		}
	}

	/** The `CompletionItemKind` of the protocol. */
	private fun kind(kind: SuggestionKind) = when (kind) {
		SuggestionKind.Element -> 7
		SuggestionKind.Component -> 7
		SuggestionKind.Prop -> 10
		SuggestionKind.Attribute -> 5
		SuggestionKind.Event -> 23
		SuggestionKind.Block -> 14
		SuggestionKind.Markup -> 3
		SuggestionKind.Variable, SuggestionKind.Parameter -> 6
		SuggestionKind.Value -> 21
		SuggestionKind.Function -> 3
		SuggestionKind.Class -> 7
		SuggestionKind.Import -> 9
		SuggestionKind.AttributeValue -> 12
		SuggestionKind.StyleClass -> 16
	}

	/** Each token is five numbers: lines and characters from the previous one, length, type and modifiers. */
	private fun semanticTokens(file: Analyzed): JsonObject {
		val positions = Positions(file.source)
		var line = 0
		var character = 0
		val data = ArrayList<JsonPrimitive>()
		for (token in tokens(file.index)) {
			val start = positions.position(token.span.start)
			val tokenLine = start.getValue("line").jsonPrimitive.int
			val tokenCharacter = start.getValue("character").jsonPrimitive.int
			val values = listOf(
				tokenLine - line,
				if (tokenLine == line) tokenCharacter - character else tokenCharacter,
				token.span.end - token.span.start,
				LEGEND.indexOf(if (token.type == TokenType.Component) componentToken else token.type.protocolName),
				token.modifiers.sumOf { 1 shl it.ordinal },
			)
			values.mapTo(data) { JsonPrimitive(it) }
			line = tokenLine
			character = tokenCharacter
		}
		return buildJsonObject { put("data", JsonArray(data)) }
	}

	/** Runs [block] with the file, and the offset, of the position of [params]. */
	private fun at(params: JsonObject, block: (Analyzed, Positions, Int) -> JsonElement): JsonElement {
		val path = path(params.document()) ?: return JsonNull
		val file = workspace.analyze(path)
		val positions = Positions(file.source)
		val position = params.getValue("position").jsonObject
		return block(file, positions, positions.offset(position.getValue("line").jsonPrimitive.int, position.getValue("character").jsonPrimitive.int))
	}

	private fun respondError(id: JsonElement, code: Int, message: String) = rpc.write(buildJsonObject {
		message()
		put("id", id)
		putJsonObject("error") {
			put("code", code)
			put("message", message)
		}
	})

	/** Only files on disk are served, an untitled document has no module. */
	private fun path(uri: String): Path? = URI(uri).takeIf { it.scheme == "file" }?.let { Path.of(it).normalize() }

	private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content

	private fun JsonObject.document() = getValue("textDocument").jsonObject.string("uri")

	private fun JsonObjectBuilder.message() {
		put("jsonrpc", "2.0")
	}

	private companion object {
		val WORKSPACE_FIRST = setOf(SuggestionKind.Component, SuggestionKind.Prop, SuggestionKind.Markup)
	}
}
