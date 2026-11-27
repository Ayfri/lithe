package io.github.ayfri.lithe.lsp.features

import io.github.ayfri.lithe.compiler.editor.RenameRefused
import io.github.ayfri.lithe.compiler.editor.Renaming
import io.github.ayfri.lithe.compiler.editor.prepareRename
import io.github.ayfri.lithe.compiler.editor.rename
import io.github.ayfri.lithe.lsp.FileEdit
import io.github.ayfri.lithe.lsp.OptionalVersionedTextDocumentIdentifier
import io.github.ayfri.lithe.lsp.PROTOCOL
import io.github.ayfri.lithe.lsp.PositionParams
import io.github.ayfri.lithe.lsp.Positions
import io.github.ayfri.lithe.lsp.PrepareRenameResult
import io.github.ayfri.lithe.lsp.RenameFile
import io.github.ayfri.lithe.lsp.RenameParams
import io.github.ayfri.lithe.lsp.RequestFailed
import io.github.ayfri.lithe.lsp.Router
import io.github.ayfri.lithe.lsp.Session
import io.github.ayfri.lithe.lsp.TextEdit
import io.github.ayfri.lithe.lsp.WorkspaceEdit
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import java.nio.file.Path

/** The reason a rename is refused is what the editor shows. */
private fun <T> refusing(block: () -> T): T = try {
	block()
} catch (refused: RenameRefused) {
	throw RequestFailed(refused.message.orEmpty())
}

private fun Session.workspaceEdit(renaming: Renaming): WorkspaceEdit {
	val edits = renaming.files.associate { changed ->
		val positions = Positions(changed.file.source)
		changed.file to changed.replacements.map { TextEdit(positions.range(it.span), it.text) }
	}
	val (file, name) = renaming.renamed ?: return WorkspaceEdit(changes = edits.mapKeys { uri(it.key) })
	if (!client.renamesFiles) throw RequestFailed("Renaming a component renames its file, which this editor can't do")
	val old = uri(file)
	val texts = edits.map { (changed, replaced) ->
		val identifier = OptionalVersionedTextDocumentIdentifier(uri(changed), JsonPrimitive(documents[Path.of(changed.key)]?.version))
		PROTOCOL.encodeToJsonElement(FileEdit(identifier, replaced))
	}
	/** The file moves once its text is edited, so that the edits name a file that exists. */
	val moved = PROTOCOL.encodeToJsonElement(RenameFile(old, old.substringBeforeLast('/') + "/$name"))
	return WorkspaceEdit(documentChanges = texts + moved)
}

fun Router.renaming(session: Session) {
	request<PositionParams, PrepareRenameResult>("textDocument/prepareRename") { params ->
		session.at(params) { file, offset ->
			val (span, name) = refusing { prepareRename(file.index, file.project, offset) }
			PrepareRenameResult(file.positions.range(span), name)
		}
	}

	request<RenameParams, WorkspaceEdit>("textDocument/rename") { params ->
		session.at(PositionParams(params.textDocument, params.position)) { file, offset ->
			val declaration = file.index.at(offset).firstNotNullOfOrNull { file.index.declarations[it.symbol] ?: file.project.declaration(it.symbol) }
			val indexes = declaration?.let { session.workspace.indexes(it) } ?: sequenceOf(file.index)
			session.workspaceEdit(refusing { rename(file.index, offset, params.newName, indexes, session.workspace::reread) })
		}
	}
}
