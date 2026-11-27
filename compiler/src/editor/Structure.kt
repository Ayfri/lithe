package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.Span

enum class EntryKind { Script, Prop, Variable, Value, Function, Class, Interface, Object, TypeAlias, Element, Component, Block, LocalMarkup, Fill, Style, Rule }

/** A line of a structure view: [span] is the whole piece and [selection], inside it, what names it. */
class Entry(
	val name: String,
	val kind: EntryKind,
	val span: Span,
	val selection: Span,
	val detail: String? = null,
	val children: List<Entry> = emptyList(),
)

enum class FoldKind { Comment, Imports }

/** Lines an editor can hide, 0-based: what follows [startLine] up to [endLine] included. */
data class Fold(val startLine: Int, val endLine: Int, val kind: FoldKind? = null)

/** What a script declares at its top level, in the order it is written: the props, then the Kotlin declarations outside any bracket. */
fun scriptDeclarations(index: FileIndex): List<Declaration> {
	val content = index.file.content
	val script = outline(index.file.source).children.firstOrNull { it.kind == PartKind.Script } ?: return emptyList()
	/** The offsets of the names written outside any bracket. */
	var depth = 0
	val top = HashSet<Int>()
	for (lexeme in lex(content, Span(script.span.start, script.span.end))) {
		if (lexeme.kind == LexKind.Symbol && lexeme.text in OPENING) depth++
		else if (lexeme.kind == LexKind.Symbol && lexeme.text in CLOSING) depth--
		else if (depth == 0) top += lexeme.start
	}
	return index.declarations.values.filter {
		it.file.key == index.file.key && (it.id is SymbolId.OfProp || it.name.start in top && it.entryKind() != null)
	}.sortedBy { it.name.start }
}

private val OPENING = setOf("{", "(", "[")
private val CLOSING = setOf("}", ")", "]")

private fun Declaration.entryKind() = when (kind) {
	SymbolKind.Prop -> EntryKind.Prop
	SymbolKind.Variable -> EntryKind.Variable
	SymbolKind.Value -> EntryKind.Value
	SymbolKind.Function -> EntryKind.Function
	SymbolKind.Class -> EntryKind.Class
	SymbolKind.Interface -> EntryKind.Interface
	SymbolKind.Object -> EntryKind.Object
	SymbolKind.TypeAlias -> EntryKind.TypeAlias
	SymbolKind.Component, SymbolKind.EnumEntry, SymbolKind.Parameter, SymbolKind.LocalMarkup, SymbolKind.Import, SymbolKind.StyleClass -> null
}

/** The tree of the script, the markup and the style blocks of a file. */
fun entries(index: FileIndex): List<Entry> {
	val props = index.project.componentOf(index.file.key)?.props.orEmpty()
	val declared = scriptDeclarations(index).map { declaration ->
		val type = (declaration.id as? SymbolId.OfProp)?.let { id -> props.firstOrNull { it.name == id.name }?.type?.code }
		Entry(declaration.text, declaration.entryKind()!!, declaration.full, declaration.name, type)
	}

	fun entries(parts: List<Part>): List<Entry> = parts.mapNotNull { part ->
		val kind = when (part.kind) {
			PartKind.Script -> EntryKind.Script
			PartKind.Style -> EntryKind.Style
			PartKind.StyleRule -> EntryKind.Rule
			PartKind.Element -> EntryKind.Element
			PartKind.Component -> EntryKind.Component
			PartKind.Block -> EntryKind.Block
			PartKind.LocalMarkup -> EntryKind.LocalMarkup
			PartKind.Value -> EntryKind.Value
			PartKind.Fill -> EntryKind.Fill
			PartKind.File, PartKind.Attribute, PartKind.Code, PartKind.Comment -> return@mapNotNull null
		}
		/** An editor refuses a name that is blank, which a file being written can hold. */
		if (part.name.isBlank()) return@mapNotNull null
		val children = if (kind == EntryKind.Script) declared else entries(part.children)
		Entry(part.name, kind, part.span, part.selection, children = children)
	}

	return entries(outline(index.file.source).children)
}

/** The lines of [file] that can be hidden, one range at most for a first line. A closing line stays visible. */
fun folds(file: EditorFile): List<Fold> {
	val content = file.content
	fun line(offset: Int) = file.source.position(offset).line - 1
	val found = ArrayList<Fold>()

	fun fold(span: Span, kind: FoldKind? = null) {
		if (span.end <= span.start) return
		val last = span.end - 1
		val closing = content.substring(content.lastIndexOf('\n', last) + 1, last + 1).trimStart()
		val closes = kind == null && CLOSERS.any(closing::startsWith)
		val start = line(span.start)
		val end = line(last) - if (closes) 1 else 0
		if (end > start) found += Fold(start, end, kind)
	}

	val root = outline(file.source)
	for (part in root.walk()) {
		when (part.kind) {
			PartKind.File, PartKind.Code -> continue
			PartKind.Comment -> fold(part.span, FoldKind.Comment)
			/** The block that holds the branches of an `@if` starts with its first branch, which folds on its own. */
			PartKind.Block -> if (part.children.none { it.kind == PartKind.Block && it.span.start == part.span.start }) fold(part.span)
			else -> fold(part.span)
		}
	}

	val script = root.children.firstOrNull { it.kind == PartKind.Script }
	if (script != null) {
		val open = ArrayDeque<Int>()
		for (lexeme in lex(content, script.span)) {
			if (lexeme.kind == LexKind.Comment) fold(lexeme.span, FoldKind.Comment)
			else if (lexeme.isSymbol("{") || lexeme.isSymbol("(")) open.addLast(lexeme.start)
			else if (lexeme.isSymbol("}") || lexeme.isSymbol(")")) open.removeLastOrNull()?.let { fold(Span(it, lexeme.end)) }
		}
	}
	val imports = parsed(file.source).imports
	if (imports.size > 1) fold(Span(imports.first().code.span.start, imports.last().code.span.end), FoldKind.Imports)

	/** The widest range of a line comes first. */
	return found.sortedWith(compareBy<Fold> { it.startLine }.thenByDescending { it.endLine }).distinctBy { it.startLine }
}

private val CLOSERS = listOf("}", ")", "</", "/>", ">")

private val SELECTABLE_CODE = setOf(PartKind.Script, PartKind.Style, PartKind.Attribute, PartKind.Code)

/** What a growing selection at [offset] takes one step after the other, the smallest first, each holding the one before. */
fun selections(file: EditorFile, offset: Int): List<Span> {
	val content = file.content
	val found = ArrayList<Span>()

	for (isWord in listOf<(Char) -> Boolean>({ it.isLetterOrDigit() || it == '_' }, { it.isLetterOrDigit() || it == '_' || it == '-' })) {
		var start = offset
		while (start > 0 && isWord(content[start - 1])) start--
		var end = offset
		while (end < content.length && isWord(content[end])) end++
		found += Span(start, end)
	}

	val parts = outline(file.source).walk().filter { offset >= it.span.start && offset <= it.span.end }.toList()
	for (part in parts) {
		found += part.span
		found += part.selection
		found += part.tags
		if (part.tags.size < 2) continue
		/** What sits between the tags. A `>` of an attribute value comes before the last attribute ends. */
		val attributes = part.children.filter { it.kind == PartKind.Attribute }.maxOfOrNull { it.span.end } ?: 0
		val opened = content.indexOf('>', maxOf(part.tags[0].end, attributes)) + 1
		val closing = part.tags[1].start - 2
		if (opened in 1..closing) found += Span(opened, closing)
	}

	parts.firstOrNull { it.kind in SELECTABLE_CODE }?.let { code ->
		val open = ArrayDeque<Lexeme>()
		for (lexeme in lex(content, code.span)) {
			if (lexeme.kind == LexKind.Text) found += lexeme.span
			else if (lexeme.kind == LexKind.Symbol && lexeme.text in OPENING) open.addLast(lexeme)
			else if (lexeme.kind == LexKind.Symbol && lexeme.text in CLOSING) open.removeLastOrNull()?.let {
				found += Span(it.end, lexeme.start)
				found += Span(it.start, lexeme.end)
			}
		}
	}

	val lineStart = content.lastIndexOf('\n', offset - 1) + 1
	val lineEnd = content.indexOf('\n', offset).let { if (it < 0) content.length else it }
	val text = content.substring(lineStart, lineEnd)
	val line = Span(lineStart + text.length - text.trimStart().length, lineStart + text.trimEnd().length)
	/** A line that cuts a piece in two isn't a step. */
	val cuts = outline(file.source).walk().any {
		val (start, end) = it.span
		start < line.end && end > line.start && (start < line.start && end < line.end || start > line.start && end > line.end)
	}
	if (!cuts) found += line

	/** Blanks around a piece aren't a step of their own, unless the cursor is in them. */
	fun trimmed(span: Span): Span {
		if (span.start == 0 && span.end == content.length) return span
		var start = span.start
		var end = span.end
		while (start < end && content[start].isWhitespace()) start++
		while (end > start && content[end - 1].isWhitespace()) end--
		return if (offset in start..end) Span(start, end) else span
	}

	val chain = ArrayList<Span>()
	for (span in found.filter { offset >= it.start && offset <= it.end && it.end > it.start }.map(::trimmed).sortedBy { it.end - it.start }) {
		val last = chain.lastOrNull()
		if (last == null || span.start <= last.start && span.end >= last.end && span != last) chain += span
	}
	return chain
}
