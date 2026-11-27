package io.github.ayfri.lithe.lsp.features

import io.github.ayfri.lithe.compiler.editor.TokenModifier
import io.github.ayfri.lithe.lsp.Client
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** What the server can do, which depends on the [client] for the diagnostics. */
fun serverCapabilities(client: Client) = buildJsonObject {
	put("positionEncoding", "utf-16")
	putJsonObject("textDocumentSync") {
		put("openClose", true)
		/** Only the changed text. */
		put("change", 2)
		put("save", true)
	}
	putJsonObject("completionProvider") {
		putJsonArray("triggerCharacters") { listOf("<", "@", " ", "/", "\"", ":", ".", "{").forEach { add(it) } }
		put("resolveProvider", true)
	}
	put("hoverProvider", true)
	putJsonObject("signatureHelpProvider") { putJsonArray("triggerCharacters") { listOf("(", ",").forEach { add(it) } } }
	put("inlayHintProvider", true)
	put("declarationProvider", true)
	put("definitionProvider", true)
	put("referencesProvider", true)
	put("documentHighlightProvider", true)
	put("linkedEditingRangeProvider", true)
	put("documentSymbolProvider", true)
	put("foldingRangeProvider", true)
	put("selectionRangeProvider", true)
	put("colorProvider", true)
	putJsonObject("codeActionProvider") { putJsonArray("codeActionKinds") { add(QUICK_FIX) } }
	putJsonObject("codeLensProvider") { put("resolveProvider", true) }
	putJsonObject("executeCommandProvider") { putJsonArray("commands") { listOf(SHOW_GENERATED, SHOW_USAGE).forEach { add(it) } } }
	putJsonObject("renameProvider") { put("prepareProvider", true) }
	putJsonObject("semanticTokensProvider") {
		putJsonObject("legend") {
			putJsonArray("tokenTypes") { TOKEN_LEGEND.forEach { add(it) } }
			putJsonArray("tokenModifiers") { TokenModifier.entries.forEach { add(it.protocolName) } }
		}
		put("range", true)
		putJsonObject("full") { put("delta", true) }
	}
	if (client.pullsDiagnostics) putJsonObject("diagnosticProvider") {
		put("identifier", "lithe")
		put("interFileDependencies", true)
		put("workspaceDiagnostics", true)
	}
	putJsonObject("workspace") {
		putJsonObject("workspaceFolders") {
			put("supported", true)
			put("changeNotifications", true)
		}
	}
}
