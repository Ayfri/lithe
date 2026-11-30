package io.github.ayfri.lithe.lsp.features

import io.github.ayfri.lithe.compiler.Span
import io.github.ayfri.lithe.compiler.editor.TokenType
import io.github.ayfri.lithe.compiler.editor.tokens
import io.github.ayfri.lithe.lsp.Analyzed
import io.github.ayfri.lithe.lsp.Client
import io.github.ayfri.lithe.lsp.DocumentParams
import io.github.ayfri.lithe.lsp.RangeParams
import io.github.ayfri.lithe.lsp.Router
import io.github.ayfri.lithe.lsp.SemanticTokens
import io.github.ayfri.lithe.lsp.SemanticTokensDelta
import io.github.ayfri.lithe.lsp.SemanticTokensDeltaParams
import io.github.ayfri.lithe.lsp.SemanticTokensEdit
import io.github.ayfri.lithe.lsp.Session
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.encodeToJsonElement
import io.github.ayfri.lithe.lsp.PROTOCOL

/** The type of components for an editor that declares it, so that a theme can color them apart from the classes, as Vue and Svelte do. */
private const val COMPONENT = "component"

/** The token types in the order of the legend, which several [TokenType] share a name of. */
val TOKEN_LEGEND = TokenType.entries.map { it.protocolName }.distinct() + COMPONENT

/**
 * The types IntelliJ IDEA gets in place of others, since it paints each type of the protocol in one of its generic colors, and a plugin's colors, such
 * as the one of composable calls, are out of reach: components take the color of functions, which sets them apart from tags, and annotations the one of
 * keywords, since it paints `decorator` like plain text. Material Darker has the same color for keywords and Kotlin annotations.
 */
private val IN_INTELLIJ = mapOf(TokenType.Component to TokenType.Function, TokenType.Annotation to TokenType.Keyword)

private fun legendIndex(type: TokenType, client: Client) = TOKEN_LEGEND.indexOf(
	if (type == TokenType.Component && client.hasComponentTokens) COMPONENT else (IN_INTELLIJ[type]?.takeIf { client.isIntelliJ } ?: type).protocolName,
)

/** Each token is five numbers: lines and characters from the previous one, length, type and modifiers. */
private fun encode(file: Analyzed, client: Client, within: Span? = null): List<Int> {
	var line = 0
	var character = 0
	val data = ArrayList<Int>()
	for (token in tokens(file.index)) {
		if (within != null && (token.span.end <= within.start || token.span.start >= within.end)) continue
		val start = file.positions.position(token.span.start)
		data += start.line - line
		data += if (start.line == line) start.character - character else start.character
		data += token.span.end - token.span.start
		data += legendIndex(token.type, client)
		data += token.modifiers.sumOf { 1 shl it.ordinal }
		line = start.line
		character = start.character
	}
	return data
}

/** The one edit that turns [old] into [new], what they share at both ends left alone. */
private fun delta(old: List<Int>, new: List<Int>): List<SemanticTokensEdit> {
	var start = 0
	while (start < old.size && start < new.size && old[start] == new[start]) start++
	if (start == old.size && start == new.size) return emptyList()
	var end = 0
	while (end < old.size - start && end < new.size - start && old[old.size - 1 - end] == new[new.size - 1 - end]) end++
	return listOf(SemanticTokensEdit(start, old.size - start - end, new.subList(start, new.size - end)))
}

fun Router.highlighting(session: Session) {
	/** The last tokens sent for each file, which a delta starts from. */
	val sent = HashMap<String, SemanticTokens>()
	var results = 0

	fun full(uri: String): SemanticTokens =
		SemanticTokens(encode(session.analyze(uri), session.client), "${results++}").also { sent[uri] = it }

	request<DocumentParams, SemanticTokens>("textDocument/semanticTokens/full") { full(it.textDocument.uri) }

	request<SemanticTokensDeltaParams, JsonElement>("textDocument/semanticTokens/full/delta") { params ->
		val previous = sent[params.textDocument.uri]?.takeIf { it.resultId == params.previousResultId }
		val current = full(params.textDocument.uri)
		if (previous == null) PROTOCOL.encodeToJsonElement(current)
		else PROTOCOL.encodeToJsonElement(SemanticTokensDelta(delta(previous.data, current.data), current.resultId))
	}

	request<RangeParams, SemanticTokens>("textDocument/semanticTokens/range") { params ->
		val file = session.analyze(params.textDocument.uri)
		SemanticTokens(encode(file, session.client, file.positions.span(params.range)))
	}
}
