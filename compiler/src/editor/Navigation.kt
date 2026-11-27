package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.Span

/** A place in a file of the workspace. */
data class Location(val file: EditorFile, val span: Span)

/** The occurrence at [offset] that a feature answers about: a declared one before any other. */
internal fun FileIndex.symbolAt(offset: Int, project: Project): Occurrence? = at(offset).firstOrNull { declaration(it.symbol, project) != null }

fun FileIndex.declaration(symbol: SymbolId, project: Project) = declarations[symbol] ?: project.declaration(symbol)

/** [symbol] or, for an import alias, what it stands for. */
private fun FileIndex.followed(symbol: SymbolId, project: Project): Declaration? {
	val declaration = declaration(symbol, project) ?: return null
	return declaration.target?.let { declaration(it, project) } ?: declaration
}

/** Where what the name at [offset] stands for is written, through an import alias. */
fun definition(index: FileIndex, project: Project, offset: Int): Location? {
	val occurrence = index.symbolAt(offset, project) ?: return null
	val declaration = index.followed(occurrence.symbol, project) ?: return null
	return Location(declaration.file, declaration.name)
}

/** Where the name at [offset] is declared in this file's terms: the import alias itself rather than what it renames. */
fun declarationOf(index: FileIndex, project: Project, offset: Int): Location? {
	val occurrence = index.symbolAt(offset, project) ?: return null
	val declaration = index.declaration(occurrence.symbol, project) ?: return null
	return Location(declaration.file, declaration.name)
}

/** The symbol a search of uses is about, with its declaration. */
fun referenced(index: FileIndex, project: Project, offset: Int): Declaration? =
	index.symbolAt(offset, project)?.let { index.declaration(it.symbol, project) }

/** The uses of [declaration] in [indexes], which hold every file that can name it. */
fun references(declaration: Declaration, indexes: Sequence<FileIndex>, includeDeclaration: Boolean): List<Location> {
	val found = LinkedHashSet<Location>()
	if (includeDeclaration && declaration.kind != SymbolKind.Component) found += Location(declaration.file, declaration.name)
	for (index in indexes) for (occurrence in index.occurrences) {
		if (occurrence.symbol != declaration.id || !includeDeclaration && occurrence.form == Form.Declaration) continue
		found += Location(index.file, occurrence.span)
	}
	return found.toList()
}

enum class HighlightKind { Text, Read, Write }

class Highlight(val span: Span, val kind: HighlightKind)

/** The other places of the file that name what is at [offset], or the other tag of the element there. */
fun highlights(index: FileIndex, project: Project, offset: Int): List<Highlight> {
	val occurrence = index.symbolAt(offset, project)
	if (occurrence != null) return index.occurrences.filter { it.symbol == occurrence.symbol }.map {
		val kind = if (it.write || it.form == Form.Declaration) HighlightKind.Write else HighlightKind.Read
		Highlight(it.span, kind)
	}.distinctBy { it.span }
	return linkedTags(index.file, offset).map { Highlight(it, HighlightKind.Text) }
}

/** The names of the start and end tag of the element or component whose tag name [offset] is on, which change together. */
fun linkedTags(file: EditorFile, offset: Int): List<Span> {
	for (element in outline(file.source).walk()) {
		val names = element.tags
		if (names.size == 2 && names.any { offset >= it.start && offset <= it.end }) return names
	}
	return emptyList()
}
