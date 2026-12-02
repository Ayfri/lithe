package io.github.ayfri.lithe.lsp.features

import io.github.ayfri.lithe.compiler.Span
import io.github.ayfri.lithe.compiler.editor.Declaration
import io.github.ayfri.lithe.compiler.editor.EditorFile
import io.github.ayfri.lithe.compiler.editor.HintKind
import io.github.ayfri.lithe.compiler.editor.Suggestion
import io.github.ayfri.lithe.compiler.editor.hints
import io.github.ayfri.lithe.compiler.editor.references
import io.github.ayfri.lithe.compiler.editor.signature
import io.github.ayfri.lithe.lsp.InlayHint
import io.github.ayfri.lithe.lsp.ParameterInformation
import io.github.ayfri.lithe.lsp.RangeParams
import io.github.ayfri.lithe.lsp.SignatureHelp
import io.github.ayfri.lithe.lsp.SignatureInformation
import io.github.ayfri.lithe.compiler.editor.SuggestionKind
import io.github.ayfri.lithe.compiler.editor.complete
import io.github.ayfri.lithe.compiler.editor.hover
import io.github.ayfri.lithe.lsp.CompletionItem
import io.github.ayfri.lithe.lsp.Hover
import io.github.ayfri.lithe.lsp.MarkupContent
import io.github.ayfri.lithe.lsp.Position
import io.github.ayfri.lithe.lsp.PositionParams
import io.github.ayfri.lithe.lsp.Positions
import io.github.ayfri.lithe.lsp.Router
import io.github.ayfri.lithe.lsp.Session
import io.github.ayfri.lithe.lsp.TextDocumentIdentifier
import io.github.ayfri.lithe.lsp.TextEdit
import kotlinx.serialization.Serializable

/** What belongs to the file and the workspace comes before what every file has. */
private val OWN = setOf(
	SuggestionKind.Component, SuggestionKind.Prop, SuggestionKind.Markup, SuggestionKind.Variable, SuggestionKind.Value, SuggestionKind.Parameter,
	SuggestionKind.Function, SuggestionKind.Class, SuggestionKind.Import, SuggestionKind.StyleClass, SuggestionKind.AttributeValue,
)

/** The `CompletionItemKind` of the protocol. */
private fun kind(kind: SuggestionKind) = when (kind) {
	SuggestionKind.Element, SuggestionKind.Component, SuggestionKind.Class -> 7
	SuggestionKind.Prop -> 10
	SuggestionKind.Attribute -> 5
	SuggestionKind.Event -> 23
	SuggestionKind.Block -> 14
	SuggestionKind.Markup, SuggestionKind.Function -> 3
	SuggestionKind.Variable, SuggestionKind.Parameter -> 6
	SuggestionKind.Value -> 21
	SuggestionKind.Import -> 9
	SuggestionKind.AttributeValue -> 12
	SuggestionKind.StyleClass -> 16
	SuggestionKind.Property -> 10
}

private fun item(suggestion: Suggestion, positions: Positions, index: Int) = CompletionItem(
	label = suggestion.label,
	kind = kind(suggestion.kind),
	detail = suggestion.detail,
	sortText = "${if (suggestion.kind in OWN) suggestion.kind.ordinal.toString().padStart(2, '0') else "99"}${suggestion.label}",
	/** A snippet, whose `$0` is the cursor. */
	insertTextFormat = 2.takeIf { "$0" in suggestion.insert },
	textEdit = TextEdit(positions.range(suggestion.replace), suggestion.insert),
	additionalTextEdits = suggestion.addImport?.let { listOf(TextEdit(positions.range(Span(suggestion.importAt, suggestion.importAt)), it)) },
	data = index.takeIf { suggestion.documentation != null },
)

fun Router.assistance(session: Session) {
	/** The documentation of the last completions, which an editor asks for one item at a time. */
	var documented = emptyList<Suggestion>()

	request<PositionParams, List<CompletionItem>>("textDocument/completion") { params ->
		session.at(params) { file, offset ->
			documented = complete(file.index, file.project, offset, session.documentation)
			documented.mapIndexed { index, suggestion -> item(suggestion, file.positions, index) }
		}
	}

	request<CompletionItem, CompletionItem>("completionItem/resolve") { item ->
		val documentation = item.data?.let(documented::getOrNull)?.takeIf { it.label == item.label }?.documentation?.invoke()
		if (documentation == null) item else item.copy(documentation = session.client.markdown(documentation))
	}

	request<RangeParams, List<InlayHint>>("textDocument/inlayHint") { params ->
		val file = session.analyze(params.textDocument.uri)
		hints(file.index, file.project, file.positions.span(params.range)).map { hint ->
			InlayHint(
				file.positions.position(hint.offset),
				hint.label,
				/** A closing label is neither a type nor a parameter. */
				kind = when (hint.kind) {
					HintKind.Type -> 1
					HintKind.Parameter -> 2
					HintKind.Label -> null
				},
				tooltip = hint.tooltip?.let { MarkupContent(it) },
				paddingLeft = hint.kind == HintKind.Label,
				paddingRight = hint.kind == HintKind.Parameter,
			)
		}
	}

	request<PositionParams, SignatureHelp?>("textDocument/signatureHelp") { params ->
		session.at(params) { file, offset ->
			signature(file.index, file.project, offset)?.let { found ->
				val information = SignatureInformation(found.label, found.parameters.map(::ParameterInformation), session.client.markdown(found.documentation), found.active)
				SignatureHelp(listOf(information), activeSignature = 0, activeParameter = found.active)
			}
		}
	}

	request<PositionParams, Hover?>("textDocument/hover") { params -> session.hover(params, kotlin = false) }

	/** The hover of an editor that resolves the Kotlin of the file itself, see [LitheHoverParams]. */
	request<LitheHoverParams, Hover?>("lithe/hover") { params -> session.hover(PositionParams(params.textDocument, params.position), params.kotlin) }
}

/**
 * [kotlin]: the editor resolves the Kotlin of the file and shows the documentation of what it finds, so the hover leaves out the guesses about the standard
 * library and the runtime, which only the type of a value can settle, and keeps what Kotlin doesn't tell: what a name is for the page, its uses and MDN.
 */
@Serializable data class LitheHoverParams(val textDocument: TextDocumentIdentifier, val position: Position, val kotlin: Boolean = false)

private fun Session.hover(params: PositionParams, kotlin: Boolean) = at(params) { file, offset ->
	hover(file.index, file.project, offset, documentation, kotlin) { declaration ->
		listOfNotNull(usages(declaration), declaredIn(declaration, file.file)).joinToString("\n\n")
	}?.let { Hover(client.markdown(it.markdown), file.positions.range(it.span)) }
}

/** A link to the file of [declaration] when it isn't [current], which an editor opens: a component, or a declaration of a `.kt` file. */
private fun Session.declaredIn(declaration: Declaration, current: EditorFile) =
	if (declaration.file.key == current.key) null else "Declared in [${declaration.file.source.path}](${uri(declaration.file)})"

/** How often the workspace uses [declaration], and in how many files. */
private fun Session.usages(declaration: Declaration): String {
	val found = references(declaration, workspace.indexes(declaration), includeDeclaration = false)
	if (found.isEmpty()) return "*Never used*"
	val files = found.map { it.file.key }.distinct()
	val times = if (found.size == 1) "once" else "${found.size} times"
	val where = if (files.singleOrNull() == declaration.file.key) "in this file" else "in ${files.size} ${if (files.size == 1) "file" else "files"}"
	return "*Used $times $where*"
}
