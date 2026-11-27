package io.github.ayfri.lithe.lsp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** The structures of the [language server protocol](https://microsoft.github.io/language-server-protocol/) the server reads and writes. */
val PROTOCOL = Json {
	ignoreUnknownKeys = true
	explicitNulls = false
	encodeDefaults = true
}

@Serializable data class Position(val line: Int, val character: Int)

@Serializable data class Range(val start: Position, val end: Position)

@Serializable data class Location(val uri: String, val range: Range)

@Serializable data class TextEdit(val range: Range, val newText: String)

@Serializable data class MarkupContent(val value: String, val kind: String = "markdown")

@Serializable data class Command(val title: String, val command: String, val arguments: List<JsonElement>? = null)

@Serializable data class TextDocumentIdentifier(val uri: String)

@Serializable data class TextDocumentItem(val uri: String, val text: String, val version: Int = 0)

@Serializable data class VersionedTextDocumentIdentifier(val uri: String, val version: Int = 0)

@Serializable data class ContentChange(val text: String, val range: Range? = null)

@Serializable data class DidOpenParams(val textDocument: TextDocumentItem)

@Serializable data class DidChangeParams(val textDocument: VersionedTextDocumentIdentifier, val contentChanges: List<ContentChange>)

@Serializable data class DocumentParams(val textDocument: TextDocumentIdentifier)

@Serializable data class PositionParams(val textDocument: TextDocumentIdentifier, val position: Position)

@Serializable data class RangeParams(val textDocument: TextDocumentIdentifier, val range: Range)

@Serializable data class ReferenceContext(val includeDeclaration: Boolean = false)

@Serializable data class ReferenceParams(val textDocument: TextDocumentIdentifier, val position: Position, val context: ReferenceContext = ReferenceContext())

@Serializable data class RenameParams(val textDocument: TextDocumentIdentifier, val position: Position, val newName: String)

@Serializable data class CompletionItem(
	val label: String,
	val kind: Int,
	val detail: String? = null,
	val documentation: MarkupContent? = null,
	val sortText: String? = null,
	val insertTextFormat: Int? = null,
	val textEdit: TextEdit? = null,
	val additionalTextEdits: List<TextEdit>? = null,
	val data: Int? = null,
)

@Serializable data class Hover(val contents: MarkupContent, val range: Range)

@Serializable data class DiagnosticRelatedInformation(val location: Location, val message: String)

@Serializable data class CodeDescription(val href: String)

@Serializable data class Diagnostic(
	val range: Range,
	val message: String,
	val severity: Int,
	val source: String = "lithe",
	val code: String? = null,
	val codeDescription: CodeDescription? = null,
	val tags: List<Int>? = null,
	val relatedInformation: List<DiagnosticRelatedInformation>? = null,
)

@Serializable data class PublishDiagnosticsParams(val uri: String, val diagnostics: List<Diagnostic>, val version: Int? = null)

/** [kind] is `full` with the [items], or `unchanged` without them when [resultId] is the one the editor has. */
@Serializable data class DocumentDiagnosticReport(val resultId: String, val kind: String, val items: List<Diagnostic>? = null)

/** [version] has to be written even when it is null, for a file that isn't open, so it is a JSON value rather than an `Int?` that is left out. */
@Serializable data class WorkspaceDocumentDiagnosticReport(
	val uri: String,
	val resultId: String,
	val kind: String,
	val version: JsonPrimitive,
	val items: List<Diagnostic>? = null,
)

@Serializable data class PreviousResultId(val uri: String, val value: String)

@Serializable data class DocumentDiagnosticParams(val textDocument: TextDocumentIdentifier, val previousResultId: String? = null)

@Serializable data class WorkspaceDiagnosticParams(val previousResultIds: List<PreviousResultId> = emptyList())

@Serializable data class WorkspaceDiagnosticReport(val items: List<WorkspaceDocumentDiagnosticReport>)

@Serializable data class SemanticTokens(val data: List<Int>, val resultId: String? = null)

@Serializable data class SemanticTokensEdit(val start: Int, val deleteCount: Int, val data: List<Int>)

@Serializable data class SemanticTokensDelta(val edits: List<SemanticTokensEdit>, val resultId: String? = null)

@Serializable data class SemanticTokensDeltaParams(val textDocument: TextDocumentIdentifier, val previousResultId: String)

@Serializable data class DocumentHighlight(val range: Range, val kind: Int)

@Serializable data class DocumentSymbol(
	val name: String,
	val kind: Int,
	val range: Range,
	val selectionRange: Range,
	val detail: String? = null,
	val children: List<DocumentSymbol> = emptyList(),
)

@Serializable data class WorkspaceSymbolParams(val query: String = "")

@Serializable data class WorkspaceSymbol(val name: String, val kind: Int, val location: Location, val containerName: String? = null)

@Serializable data class FoldingRange(val startLine: Int, val endLine: Int, val startCharacter: Int? = null, val endCharacter: Int? = null, val kind: String? = null)

@Serializable data class SelectionRangeParams(val textDocument: TextDocumentIdentifier, val positions: List<Position>)

@Serializable data class SelectionRange(val range: Range, val parent: SelectionRange? = null)

@Serializable data class LinkedEditingRanges(val ranges: List<Range>, val wordPattern: String? = null)

@Serializable data class DocumentLink(val range: Range, val target: String, val tooltip: String? = null)

@Serializable data class Color(val red: Double, val green: Double, val blue: Double, val alpha: Double)

@Serializable data class ColorInformation(val range: Range, val color: Color)

@Serializable data class ColorPresentationParams(val textDocument: TextDocumentIdentifier, val color: Color, val range: Range)

@Serializable data class ColorPresentation(val label: String, val textEdit: TextEdit)

@Serializable data class ParameterInformation(val label: String, val documentation: MarkupContent? = null)

@Serializable data class SignatureInformation(
	val label: String,
	val parameters: List<ParameterInformation>,
	val documentation: MarkupContent? = null,
	val activeParameter: Int? = null,
)

@Serializable data class SignatureHelp(val signatures: List<SignatureInformation>, val activeSignature: Int = 0, val activeParameter: Int = 0)

@Serializable data class InlayHint(
	val position: Position,
	val label: String,
	val kind: Int? = null,
	val tooltip: MarkupContent? = null,
	val paddingLeft: Boolean = false,
	val paddingRight: Boolean = false,
)

@Serializable data class FileEdit(val textDocument: OptionalVersionedTextDocumentIdentifier, val edits: List<TextEdit>)

/** An editor refuses an edit whose [version] is left out, null being how a file that isn't open is named. */
@Serializable data class OptionalVersionedTextDocumentIdentifier(val uri: String, val version: JsonPrimitive)

@Serializable data class RenameFile(val oldUri: String, val newUri: String, val kind: String = "rename")

/** Either `changes`, edits by file, or `documentChanges`, edits and file operations in order. */
@Serializable data class WorkspaceEdit(val changes: Map<String, List<TextEdit>>? = null, val documentChanges: List<JsonElement>? = null)

@Serializable data class PrepareRenameResult(val range: Range, val placeholder: String)

@Serializable data class CodeActionContext(val diagnostics: List<Diagnostic> = emptyList(), val only: List<String>? = null)

@Serializable data class CodeActionParams(val textDocument: TextDocumentIdentifier, val range: Range, val context: CodeActionContext = CodeActionContext())

@Serializable data class CodeAction(
	val title: String,
	val kind: String,
	val edit: WorkspaceEdit,
	val diagnostics: List<Diagnostic>? = null,
	val isPreferred: Boolean = false,
)

/** A lens without a [command] is resolved from its [data] once it shows. */
@Serializable data class CodeLens(val range: Range, val command: Command? = null, val data: JsonElement? = null)

@Serializable data class ExecuteCommandParams(val command: String, val arguments: List<JsonElement> = emptyList())

@Serializable data class ShowDocumentParams(val uri: String, val takeFocus: Boolean = true, val selection: Range? = null)

@Serializable data class CallHierarchyItem(
	val name: String,
	val kind: Int,
	val uri: String,
	val range: Range,
	val selectionRange: Range,
	val detail: String? = null,
	val data: String? = null,
)

@Serializable data class CallHierarchyItemParams(val item: CallHierarchyItem)

@Serializable data class CallHierarchyIncomingCall(val from: CallHierarchyItem, val fromRanges: List<Range>)

@Serializable data class CallHierarchyOutgoingCall(val to: CallHierarchyItem, val fromRanges: List<Range>)

@Serializable data class FormattingOptions(val tabSize: Int = 4, val insertSpaces: Boolean = false)

@Serializable data class FormattingParams(val textDocument: TextDocumentIdentifier, val options: FormattingOptions = FormattingOptions())

@Serializable data class RangeFormattingParams(val textDocument: TextDocumentIdentifier, val range: Range, val options: FormattingOptions = FormattingOptions())

@Serializable data class OnTypeFormattingParams(
	val textDocument: TextDocumentIdentifier,
	val position: Position,
	val ch: String,
	val options: FormattingOptions = FormattingOptions(),
)

@Serializable data class FileRename(val oldUri: String, val newUri: String)

@Serializable data class RenameFilesParams(val files: List<FileRename>)

@Serializable data class WorkspaceFolder(val uri: String, val name: String = "")

@Serializable data class WorkspaceFoldersChange(val added: List<WorkspaceFolder> = emptyList(), val removed: List<WorkspaceFolder> = emptyList())

@Serializable data class DidChangeWorkspaceFoldersParams(val event: WorkspaceFoldersChange)

/** A [type] of 1 is an error. */
@Serializable data class LogMessageParams(val type: Int, val message: String)

@Serializable data class ClientInfo(val name: String = "", val version: String? = null)

@Serializable data class InitializeParams(
	val capabilities: JsonElement? = null,
	val clientInfo: ClientInfo? = null,
	val rootUri: String? = null,
	val workspaceFolders: List<WorkspaceFolder>? = null,
	val initializationOptions: JsonElement? = null,
)
