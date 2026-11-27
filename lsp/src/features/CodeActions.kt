package io.github.ayfri.lithe.lsp.features

import io.github.ayfri.lithe.compiler.editor.fixes
import io.github.ayfri.lithe.lsp.CodeAction
import io.github.ayfri.lithe.lsp.CodeActionParams
import io.github.ayfri.lithe.lsp.Router
import io.github.ayfri.lithe.lsp.Session
import io.github.ayfri.lithe.lsp.TextEdit
import io.github.ayfri.lithe.lsp.WorkspaceEdit

const val QUICK_FIX = "quickfix"

/** The fixes of the warnings under the cursor or the selection, and the imports of the names there. */
fun Router.codeActions(session: Session) {
	request<CodeActionParams, List<CodeAction>>("textDocument/codeAction") { params ->
		/** An empty kind stands for every one. */
		if (params.context.only?.none { it.isEmpty() || it == QUICK_FIX } == true) return@request emptyList()
		val file = session.analyze(params.textDocument.uri)
		val within = file.positions.span(params.range)
		val diagnostics = file.compiled.diagnostics.filter {
			val shown = underlined(it)
			it.code != null && shown.start <= within.end && shown.end >= within.start
		}
		fixes(file.index, diagnostics, within, session.workspace::indexes).map { fix ->
			val edits = fix.replacements.map { TextEdit(file.positions.range(it.span), it.text) }
			CodeAction(
				fix.title,
				QUICK_FIX,
				WorkspaceEdit(changes = mapOf(params.textDocument.uri to edits)),
				fix.about?.let { listOf(file.published(it)) },
				fix.preferred,
			)
		}
	}
}
