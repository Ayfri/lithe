package io.github.ayfri.lithe.lsp

import io.github.ayfri.lithe.compiler.editor.EditorFile
import io.github.ayfri.lithe.compiler.editor.WebDocumentation
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.serializer
import java.nio.file.Path

/** What the protocol refuses a request with, when it is not a bug of the server. */
class RequestFailed(message: String, val code: Int = REQUEST_FAILED) : Exception(message) {
	companion object {
		const val PARSE_ERROR = -32700
		const val INVALID_REQUEST = -32600
		const val METHOD_NOT_FOUND = -32601
		const val INVALID_PARAMS = -32602
		const val INTERNAL_ERROR = -32603
		const val NOT_INITIALIZED = -32002
		const val CANCELLED = -32800
		const val REQUEST_FAILED = -32803
		const val CONTENT_MODIFIED = -32801
	}
}

/** Whether the server goes on after this failure of a handler. A deep markup overflows the stack and leaves the JVM sound, the other VM errors don't. */
internal fun Throwable.recoverable() = this !is VirtualMachineError || this is StackOverflowError

/** What the editor said it can do, which decides what the server sends it. */
class Client(private val capabilities: JsonElement?, val name: String, private val options: JsonElement?) {
	private fun at(vararg path: String): JsonElement? =
		path.fold(capabilities) { element, key -> (element as? JsonObject)?.get(key) }

	private fun supports(vararg path: String) = at(*path)?.let { it is JsonObject || it.jsonPrimitive.booleanOrNull == true } == true

	val isIntelliJ get() = "IntelliJ" in name || "JetBrains" in name

	/** The server then answers when asked instead of sending the diagnostics on its own. */
	val pullsDiagnostics = supports("textDocument", "diagnostic")
	val refreshesDiagnostics = supports("workspace", "diagnostics", "refreshSupport")
	val refreshesTokens = supports("workspace", "semanticTokens", "refreshSupport")
	val refreshesHints = supports("workspace", "inlayHint", "refreshSupport")
	val refreshesLenses = supports("workspace", "codeLens", "refreshSupport")
	/** Whether the server can open a file in the editor. */
	val showsDocuments = supports("window", "showDocument", "support")
	val watchesFiles = supports("workspace", "didChangeWatchedFiles", "dynamicRegistration")
	val renamesFiles = (at("workspace", "workspaceEdit", "resourceOperations") as? kotlinx.serialization.json.JsonArray)
		?.any { it.jsonPrimitive.contentOrNull == "rename" } == true
	val showsProgress = supports("window", "workDoneProgress")

	/** Whether the editor declares a `component` token type of its own, which the VS Code extension does. */
	val hasComponentTokens = (options as? JsonObject)?.get("componentTokens")?.jsonPrimitive?.booleanOrNull == true

	/** The command of the editor that lists places, which a code lens runs. */
	val referencesCommand = (options as? JsonObject)?.get("referencesCommand")?.jsonPrimitive?.contentOrNull

	/**
	 * The language the editor colors the Kotlin code blocks of a hover with, when it has one that colors them better than `kotlin`: the VS Code extension
	 * declares a grammar of its own, which adds to a Kotlin grammar what that one leaves out.
	 */
	val codeLanguage = (options as? JsonObject)?.get("codeLanguage")?.jsonPrimitive?.contentOrNull

	/**
	 * The language the editor colors the markup code blocks of a hover with, the one of `.lithe` files, where `html` colors neither the `@` blocks nor the
	 * Kotlin of `{ }`. Without it they stay `html`, which an editor that doesn't know Lithe still colors.
	 */
	val markupLanguage = (options as? JsonObject)?.get("markupLanguage")?.jsonPrimitive?.contentOrNull

	/** [text] with its Kotlin and markup code blocks in the languages the editor colors them with. */
	fun markdown(text: String) = MarkupContent(
		text.let { if (codeLanguage == null) it else it.replace("```kotlin\n", "```$codeLanguage\n") }
			.let { if (markupLanguage == null) it else it.replace("```html\n", "```$markupLanguage\n") }
	)

	/** Where an installation of a JetBrains IDE is, whose documentation hovers show. */
	val ideHome = (options as? JsonObject)?.get("ideHome")?.jsonPrimitive?.contentOrNull
}

/** What the features of the server share: the open documents, the workspace, the editor and the documentation. */
class Session(private val rpc: JsonRpc) {
	val documents = Documents()
	val workspace = Workspace(documents)
	var client = Client(null, "", null)
	var documentation: WebDocumentation = WebDocumentation.None

	/** Whether the diagnostics the server pushes are older than the last change. */
	var stale = false
	private var requests = 0

	/** The path of [uri], which has to name a file. */
	fun path(uri: String): Path = pathOf(uri) ?: throw RequestFailed("`$uri` isn't a file", RequestFailed.INVALID_PARAMS)

	fun analyze(uri: String) = workspace.analyze(path(uri))

	/** The URI of [file], as the editor writes it for an open one. */
	fun uri(file: EditorFile) = documents.uri(Path.of(file.key))

	fun location(location: io.github.ayfri.lithe.compiler.editor.Location) =
		Location(uri(location.file), Positions(location.file.source).range(location.span))

	/** Files changed outside of what is typed in one of them, which may change what every file shows. */
	fun changed() {
		workspace.changed()
		stale = true
		refresh()
	}

	/**
	 * The text of the open file [path] changed. The editor asks about that file again on its own, so it is only asked to read the others again when
	 * [shared], what they see of it, changed too: a refresh reads every open file again.
	 */
	fun edited(path: Path, shared: Boolean) {
		workspace.edited(path)
		stale = true
		if (shared) refresh()
	}

	fun refresh() {
		if (client.pullsDiagnostics && client.refreshesDiagnostics) call("workspace/diagnostic/refresh")
		if (client.refreshesTokens) call("workspace/semanticTokens/refresh")
		if (client.refreshesHints) call("workspace/inlayHint/refresh")
		if (client.refreshesLenses) call("workspace/codeLens/refresh")
	}

	/** A request of the server, whose answer it ignores. */
	fun call(method: String, params: JsonElement = JsonNull) = rpc.write(buildJsonObject {
		put("jsonrpc", "2.0")
		put("id", "lithe-${requests++}")
		put("method", method)
		if (params != JsonNull) put("params", params)
	})

	inline fun <reified P> notify(method: String, params: P) = send(method, PROTOCOL.encodeToJsonElement(params))

	fun send(method: String, params: JsonElement) = rpc.write(buildJsonObject {
		put("jsonrpc", "2.0")
		put("method", method)
		put("params", params)
	})
}

/** The methods the server answers, each with the structures it reads and writes. */
class Router {
	val requests = HashMap<String, (JsonElement) -> JsonElement>()
	val notifications = HashMap<String, (JsonElement) -> Unit>()

	inline fun <reified P, reified R> request(method: String, noinline handle: (P) -> R) {
		requests[method] = { params -> PROTOCOL.encodeToJsonElement(serializer<R>(), handle(PROTOCOL.decodeFromJsonElement(serializer<P>(), params))) }
	}

	inline fun <reified P> notification(method: String, noinline handle: (P) -> Unit) {
		notifications[method] = { params -> handle(PROTOCOL.decodeFromJsonElement<P>(params)) }
	}
}
