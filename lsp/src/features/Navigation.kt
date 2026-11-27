package io.github.ayfri.lithe.lsp.features

import io.github.ayfri.lithe.compiler.editor.HighlightKind
import io.github.ayfri.lithe.compiler.editor.declarationOf
import io.github.ayfri.lithe.compiler.editor.definition
import io.github.ayfri.lithe.compiler.editor.highlights
import io.github.ayfri.lithe.compiler.editor.linkedTags
import io.github.ayfri.lithe.compiler.editor.referenced
import io.github.ayfri.lithe.compiler.editor.references
import io.github.ayfri.lithe.lsp.Analyzed
import io.github.ayfri.lithe.lsp.DocumentHighlight
import io.github.ayfri.lithe.lsp.LinkedEditingRanges
import io.github.ayfri.lithe.lsp.Location
import io.github.ayfri.lithe.lsp.PositionParams
import io.github.ayfri.lithe.lsp.ReferenceParams
import io.github.ayfri.lithe.lsp.Router
import io.github.ayfri.lithe.lsp.Session

/** Runs [block] with the file of a position and the offset there. */
fun <T> Session.at(params: PositionParams, block: (Analyzed, Int) -> T): T {
	val file = analyze(params.textDocument.uri)
	return block(file, file.positions.offset(params.position))
}

fun Router.navigation(session: Session) {
	request<PositionParams, Location?>("textDocument/definition") { params ->
		session.at(params) { file, offset -> definition(file.index, file.project, offset)?.let(session::location) }
	}

	request<PositionParams, Location?>("textDocument/declaration") { params ->
		session.at(params) { file, offset -> declarationOf(file.index, file.project, offset)?.let(session::location) }
	}

	request<ReferenceParams, List<Location>>("textDocument/references") { params ->
		session.at(PositionParams(params.textDocument, params.position)) { file, offset ->
			val declaration = referenced(file.index, file.project, offset) ?: return@at emptyList()
			references(declaration, session.workspace.indexes(declaration), params.context.includeDeclaration).map(session::location)
		}
	}

	request<PositionParams, List<DocumentHighlight>>("textDocument/documentHighlight") { params ->
		session.at(params) { file, offset ->
			highlights(file.index, file.project, offset).map {
				val kind = when (it.kind) {
					HighlightKind.Text -> 1
					HighlightKind.Read -> 2
					HighlightKind.Write -> 3
				}
				DocumentHighlight(file.positions.range(it.span), kind)
			}
		}
	}

	request<PositionParams, LinkedEditingRanges?>("textDocument/linkedEditingRange") { params ->
		session.at(params) { file, offset ->
			linkedTags(file.file, offset).takeIf { it.isNotEmpty() }
				?.let { spans -> LinkedEditingRanges(spans.map(file.positions::range), "[A-Za-z][\\w-]*") }
		}
	}
}
