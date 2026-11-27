package io.github.ayfri.lithe.lsp.features

import io.github.ayfri.lithe.compiler.editor.Entry
import io.github.ayfri.lithe.compiler.editor.EntryKind
import io.github.ayfri.lithe.compiler.editor.Rgba
import io.github.ayfri.lithe.compiler.editor.colorTexts
import io.github.ayfri.lithe.compiler.editor.colors
import io.github.ayfri.lithe.compiler.editor.entries
import io.github.ayfri.lithe.compiler.editor.folds
import io.github.ayfri.lithe.compiler.editor.selections
import io.github.ayfri.lithe.lsp.Color
import io.github.ayfri.lithe.lsp.ColorInformation
import io.github.ayfri.lithe.lsp.ColorPresentation
import io.github.ayfri.lithe.lsp.ColorPresentationParams
import io.github.ayfri.lithe.lsp.DocumentParams
import io.github.ayfri.lithe.lsp.DocumentSymbol
import io.github.ayfri.lithe.lsp.FoldingRange
import io.github.ayfri.lithe.lsp.Range
import io.github.ayfri.lithe.lsp.Router
import io.github.ayfri.lithe.lsp.SelectionRange
import io.github.ayfri.lithe.lsp.SelectionRangeParams
import io.github.ayfri.lithe.lsp.Session
import io.github.ayfri.lithe.lsp.TextEdit

/** The `SymbolKind` of the protocol, which gives an entry its icon. */
private val EntryKind.symbolKind
	get() = when (this) {
		EntryKind.Script, EntryKind.Style -> 2
		EntryKind.Block -> 3
		EntryKind.Class, EntryKind.Component -> 5
		EntryKind.Prop, EntryKind.Rule -> 7
		EntryKind.Element -> 8
		EntryKind.Interface -> 11
		EntryKind.Function, EntryKind.LocalMarkup -> 12
		EntryKind.Variable -> 13
		EntryKind.Value -> 14
		EntryKind.Object -> 19
		EntryKind.Fill -> 20
		EntryKind.TypeAlias -> 23
	}

/** The structure view, folding, growing selections and colors of a file. */
fun Router.structure(session: Session) {
	request<DocumentParams, List<DocumentSymbol>>("textDocument/documentSymbol") { params ->
		val file = session.analyze(params.textDocument.uri)
		fun symbol(entry: Entry): DocumentSymbol = DocumentSymbol(
			entry.name,
			entry.kind.symbolKind,
			file.positions.range(entry.span),
			file.positions.range(entry.selection),
			entry.detail,
			entry.children.map(::symbol),
		)
		entries(file.index).map(::symbol)
	}

	request<DocumentParams, List<FoldingRange>>("textDocument/foldingRange") { params ->
		folds(session.analyze(params.textDocument.uri).file).map { FoldingRange(it.startLine, it.endLine, kind = it.kind?.name?.lowercase()) }
	}

	request<SelectionRangeParams, List<SelectionRange>>("textDocument/selectionRange") { params ->
		val file = session.analyze(params.textDocument.uri)
		params.positions.map { position ->
			selections(file.file, file.positions.offset(position)).asReversed()
				.fold(null as SelectionRange?) { parent, span -> SelectionRange(file.positions.range(span), parent) }
				/** The protocol wants a range for each position, an empty file included. */
				?: SelectionRange(Range(position, position))
		}
	}

	request<DocumentParams, List<ColorInformation>>("textDocument/documentColor") { params ->
		val file = session.analyze(params.textDocument.uri)
		colors(file.source).map { value ->
			val color = value.color
			ColorInformation(file.positions.range(value.span), Color(color.red, color.green, color.blue, color.alpha))
		}
	}

	request<ColorPresentationParams, List<ColorPresentation>>("textDocument/colorPresentation") { params ->
		val file = session.analyze(params.textDocument.uri)
		val span = file.positions.span(params.range)
		val color = params.color
		colorTexts(file.source.content.substring(span.start, span.end), Rgba(color.red, color.green, color.blue, color.alpha))
			.map { ColorPresentation(it, TextEdit(params.range, it)) }
	}
}
