package io.github.ayfri.lithe.lsp.features

import io.github.ayfri.lithe.compiler.DiagnosticCode
import io.github.ayfri.lithe.compiler.Span
import io.github.ayfri.lithe.lsp.Analyzed
import io.github.ayfri.lithe.lsp.Diagnostic
import io.github.ayfri.lithe.lsp.DocumentDiagnosticParams
import io.github.ayfri.lithe.lsp.DocumentDiagnosticReport
import io.github.ayfri.lithe.lsp.PROTOCOL
import io.github.ayfri.lithe.lsp.PublishDiagnosticsParams
import io.github.ayfri.lithe.lsp.Router
import io.github.ayfri.lithe.lsp.Session
import io.github.ayfri.lithe.lsp.WorkspaceDiagnosticParams
import io.github.ayfri.lithe.lsp.WorkspaceDiagnosticReport
import io.github.ayfri.lithe.lsp.WorkspaceDocumentDiagnosticReport
import io.github.ayfri.lithe.lsp.recoverable
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Path
import kotlin.io.path.extension
import io.github.ayfri.lithe.compiler.Diagnostic as CompilerDiagnostic

private const val ERROR = 1
private const val WARNING = 2
/** The tag of the protocol that fades code nothing needs. */
private const val UNNECESSARY = 1
private val UNNEEDED = setOf(DiagnosticCode.UnusedDeclaration, DiagnosticCode.UnusedProp, DiagnosticCode.UnusedSelector)

/** What an editor underlines of a diagnostic: a span can cover a whole element, only its first line is. */
fun underlined(diagnostic: CompilerDiagnostic): Span {
	val content = diagnostic.source.content
	val lineEnd = content.indexOf('\n', diagnostic.span.start).let { if (it < 0) content.length else it }
	return Span(diagnostic.span.start, minOf(diagnostic.span.end, lineEnd))
}

/** [diagnostic] as the protocol writes it. */
fun Analyzed.published(diagnostic: CompilerDiagnostic) = Diagnostic(
	positions.range(underlined(diagnostic)),
	diagnostic.message,
	if (diagnostic.warning) WARNING else ERROR,
	code = diagnostic.code?.id,
	tags = listOf(UNNECESSARY).takeIf { diagnostic.code in UNNEEDED },
)

/** The errors and warnings a build reports for [path]. */
fun Session.diagnose(path: Path): List<Diagnostic> {
	val file = workspace.analyze(path)
	return file.compiled.diagnostics.map { file.published(it) }
}

/** Sends the diagnostics of the open files to an editor that doesn't ask for them. */
fun publishDiagnostics(session: Session) {
	session.stale = false
	if (session.client.pullsDiagnostics) return
	for (document in session.documents.all.filter { it.path.extension == "lithe" }) {
		try {
			session.notify("textDocument/publishDiagnostics", PublishDiagnosticsParams(document.uri, session.diagnose(document.path), document.version))
		} catch (failure: Throwable) {
			if (!failure.recoverable()) throw failure
			/** The diagnostics of the last text that compiled stay until the next change. */
			failure.printStackTrace()
		}
	}
}

/** Tells apart two lists of diagnostics, for an editor that already has one. */
private fun resultId(items: List<Diagnostic>) = PROTOCOL.encodeToString(items).hashCode().toUInt().toString(16)

fun Router.diagnostics(session: Session) {
	request<DocumentDiagnosticParams, DocumentDiagnosticReport>("textDocument/diagnostic") { params ->
		val items = session.diagnose(session.path(params.textDocument.uri))
		val id = resultId(items)
		if (id == params.previousResultId) DocumentDiagnosticReport(id, "unchanged") else DocumentDiagnosticReport(id, "full", items)
	}

	/** The files nobody opened are only compiled again after a change. */
	var computed = -1
	val reports = LinkedHashMap<Path, Pair<String, List<Diagnostic>>>()
	request<WorkspaceDiagnosticParams, WorkspaceDiagnosticReport>("workspace/diagnostic") { params ->
		if (computed != session.workspace.generation) {
			reports.clear()
			for (path in session.workspace.files()) {
				val items = session.diagnose(path)
				reports[path] = resultId(items) to items
			}
			computed = session.workspace.generation
		}
		val previous = params.previousResultIds.associate { it.uri to it.value }
		WorkspaceDiagnosticReport(
			reports.map { (path, report) ->
				val (id, items) = report
				val uri = session.documents.uri(path)
				val version = JsonPrimitive(session.documents[path]?.version)
				if (previous[uri] == id) WorkspaceDocumentDiagnosticReport(uri, id, "unchanged", version)
				else WorkspaceDocumentDiagnosticReport(uri, id, "full", version, items)
			},
		)
	}
}
