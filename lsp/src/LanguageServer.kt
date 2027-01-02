package io.github.ayfri.lithe.lsp

import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.editor.Component
import io.github.ayfri.lithe.compiler.editor.WebDocumentation
import io.github.ayfri.lithe.lsp.features.assistance
import io.github.ayfri.lithe.lsp.features.codeActions
import io.github.ayfri.lithe.lsp.features.codeLenses
import io.github.ayfri.lithe.lsp.features.diagnostics
import io.github.ayfri.lithe.lsp.features.highlighting
import io.github.ayfri.lithe.lsp.features.kotlin
import io.github.ayfri.lithe.lsp.features.navigation
import io.github.ayfri.lithe.lsp.features.publishDiagnostics
import io.github.ayfri.lithe.lsp.features.renaming
import io.github.ayfri.lithe.lsp.features.serverCapabilities
import io.github.ayfri.lithe.lsp.features.structure
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.name

private val WATCHED = listOf("**/*.lithe", "**/*.kt", "**/module.yaml", "**/build.gradle.kts", "**/build.gradle", "**/.editorconfig", "**/generated/lithe/**/suppressed.txt")
/** The `MessageType` of the protocol for information. */
private const val INFO = 3

/**
 * The language server of `.lithe` files: it reports what the build reports as a file is typed, and knows what every name of a component stands for.
 * Kotlin types are only known to the Kotlin compiler, which a build runs. [documentation] gives the web documentation of the editor, when it has one.
 */
class LanguageServer(input: InputStream, output: OutputStream, private val documentation: (Client) -> WebDocumentation = { WebDocumentation.None }) {
	private val rpc = JsonRpc(input, output)
	private val session = Session(rpc)
	private val router = Router().apply {
		synchronization()
		diagnostics(session)
		highlighting(session)
		navigation(session)
		assistance(session)
		renaming(session)
		structure(session)
		codeActions(session)
		codeLenses(session)
		kotlin(session)
	}

	/** Messages read ahead, where a cancellation of a request waiting its turn is found. */
	private val queue = ArrayDeque<JsonObject>()
	private var initialized = false
	private var shutdown = false

	/** Serves until `exit` or the end of the input, and returns the exit code the protocol asks for. */
	fun serve(): Int {
		while (true) {
			if (queue.isEmpty()) queue.addLast(rpc.read() ?: return 1)
			while (rpc.pending) queue.addLast(rpc.read() ?: break)
			val message = queue.removeFirst()
			val method = message.method
			val id = message["id"]
			val params = message["params"] ?: JsonObject(emptyMap())
			if (method == "exit") return if (shutdown) 0 else 1
			when {
				/** A message without a method is an answer to a request of the server, unless it asks for something. */
				method == null -> if (id != null && "result" !in message && "error" !in message) {
					rpc.writeError(id, RequestFailed.INVALID_REQUEST, "a request has no method")
				}
				id == null -> notified(method, params)
				queue.any { cancels(it, id) } -> rpc.writeError(id, RequestFailed.CANCELLED, "$method was cancelled")
				else -> requested(id, method, params)
			}
			/** While the user types, the changes arrive faster than they compile, so only the last text is checked. */
			if (session.stale && queue.isEmpty() && !rpc.pending) publishDiagnostics(session)
		}
	}

	/** The method of a message, null for an answer and for a `method` that isn't a string. */
	private val JsonObject.method get() = (this["method"] as? JsonPrimitive)?.contentOrNull

	private fun cancels(message: JsonObject, id: JsonElement) =
		message.method == "$/cancelRequest" && (message["params"] as? JsonObject)?.get("id") == id

	private fun requested(id: JsonElement, method: String, params: JsonElement) {
		try {
			/** An editor that asks about a file expects the diagnostics of the text it asks about to be on their way. */
			if (initialized && !shutdown && session.stale) publishDiagnostics(session)
			val result = when {
				method == "initialize" -> initialize(params)
				!initialized -> throw RequestFailed("the server isn't initialized", RequestFailed.NOT_INITIALIZED)
				shutdown -> throw RequestFailed("the server is shutting down", RequestFailed.INVALID_REQUEST)
				method == "shutdown" -> JsonNull.also { shutdown = true }
				else -> (router.requests[method] ?: throw RequestFailed("$method isn't supported", RequestFailed.METHOD_NOT_FOUND))(params)
			}
			rpc.write(buildJsonObject {
				put("jsonrpc", "2.0")
				put("id", id)
				put("result", result)
			})
		} catch (failure: RequestFailed) {
			rpc.writeError(id, failure.code, failure.message.orEmpty())
		} catch (failure: SerializationException) {
			rpc.writeError(id, RequestFailed.INVALID_PARAMS, failure.message.orEmpty())
		} catch (failure: Throwable) {
			if (!failure.recoverable()) throw failure
			failure.printStackTrace()
			rpc.writeError(id, RequestFailed.INTERNAL_ERROR, failure.toString())
		}
	}

	private fun notified(method: String, params: JsonElement) {
		if (!initialized || shutdown) return
		try {
			router.notifications[method]?.invoke(params)
		} catch (failure: Throwable) {
			if (!failure.recoverable()) throw failure
			failure.printStackTrace()
			session.notify("window/logMessage", LogMessageParams(1, "$method failed: $failure"))
		}
	}

	private fun initialize(params: JsonElement): JsonElement {
		if (initialized) throw RequestFailed("the server is initialized already", RequestFailed.INVALID_REQUEST)
		val given = PROTOCOL.decodeFromJsonElement<InitializeParams>(params)
		session.client = Client(given.capabilities, given.clientInfo?.name.orEmpty(), given.initializationOptions)
		session.documentation = documentation(session.client)
		val origin = session.documentation.origin ?: "none, hovers only describe what Lithe knows"
		session.notify("window/logMessage", LogMessageParams(INFO, "Documentation: $origin"))
		val folders = given.workspaceFolders?.map { it.uri } ?: listOfNotNull(given.rootUri)
		folders.mapNotNullTo(session.workspace.roots, ::pathOf)
		initialized = true
		return buildJsonObject {
			put("capabilities", serverCapabilities(session.client))
			/** No version: the server ships inside each editor, whose own version is the one to report. */
			putJsonObject("serverInfo") {
				put("name", "lithe")
			}
		}
	}

	private fun Router.synchronization() {
		notification<JsonElement>("initialized") { if (session.client.watchesFiles) watchFiles() }
		notification<DidOpenParams>("textDocument/didOpen") { params ->
			params.textDocument.let { session.documents.open(it.uri, it.text, it.version) } ?: return@notification
			/** The editor asks about the file it opens, the others see what they saw. */
			session.workspace.changed()
			session.stale = true
		}
		notification<DidChangeParams>("textDocument/didChange") { params ->
			val path = session.path(params.textDocument.uri)
			val document = session.documents[path] ?: return@notification
			val before = shared(path, document.text)
			document.apply(params.contentChanges, params.textDocument.version)
			session.edited(path, shared(path, document.text) != before)
		}
		notification<DocumentParams>("textDocument/didClose") { params ->
			val document = session.documents.close(params.textDocument.uri) ?: return@notification
			if (!session.client.pullsDiagnostics) {
				session.notify("textDocument/publishDiagnostics", PublishDiagnosticsParams(document.uri, emptyList()))
			}
			session.changed()
		}
		notification<JsonElement>("textDocument/didSave") {
			session.workspace.saved()
			if (session.client.pullsDiagnostics && session.client.refreshesDiagnostics) session.call("workspace/diagnostic/refresh")
		}
		notification<JsonElement>("workspace/didChangeWatchedFiles") { session.changed() }
		notification<DidChangeWorkspaceFoldersParams>("workspace/didChangeWorkspaceFolders") { params ->
			params.event.removed.mapNotNull { pathOf(it.uri) }.forEach(session.workspace.roots::remove)
			params.event.added.mapNotNullTo(session.workspace.roots) { pathOf(it.uri) }
			session.changed()
		}
	}

	/** What the other files see of the file at [path]: the props of a component, and all of any other file. */
	private fun shared(path: Path, text: String) =
		if (path.extension != "lithe") text else Component(LitheSource("src/${path.name}", text)).signature

	/** Asks the editor to tell when a source file changes outside of the open documents. */
	private fun watchFiles() = session.call("client/registerCapability", buildJsonObject {
		putJsonArray("registrations") {
			addJsonObject {
				put("id", "lithe-files")
				put("method", "workspace/didChangeWatchedFiles")
				putJsonObject("registerOptions") {
					putJsonArray("watchers") {
						for (pattern in WATCHED) addJsonObject { put("globPattern", pattern) }
					}
				}
			}
		}
	})
}
