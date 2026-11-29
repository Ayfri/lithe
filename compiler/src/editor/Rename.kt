package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.BLOCK_NAMES
import io.github.ayfri.lithe.compiler.HARD_KEYWORDS
import io.github.ayfri.lithe.compiler.IDENTIFIER
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.RESERVED_NAMES
import io.github.ayfri.lithe.compiler.Span
import io.github.ayfri.lithe.compiler.changeCallback

/** Why a name can't be renamed, or not to this, as the editor shows it. */
class RenameRefused(message: String) : Exception(message)

class Replacement(val span: Span, val text: String)

class FileReplacements(val file: EditorFile, val replacements: List<Replacement>)

/** What a rename writes: the edits of each file, and the new name of the [renamed] file for a component. */
class Renaming(val files: List<FileReplacements>, val renamed: Pair<EditorFile, String>?)

private val CLASS_NAME = Regex("-?[A-Za-z_\\x{80}-\\x{10FFFF}][\\w\\x{80}-\\x{10FFFF}-]*")

/** The occurrence a rename at [offset] is about, with its declaration: the value of a shorthand comes before the attribute it also names. */
private fun target(index: FileIndex, project: Project, offset: Int): Pair<Occurrence, Declaration> {
	val occurrence = index.symbolAt(offset, project) ?: throw RenameRefused("Nothing here can be renamed")
	val declaration = index.declaration(occurrence.symbol, project) ?: throw RenameRefused("Nothing here can be renamed")
	if (!declaration.file.source.path.endsWith(".lithe") && declaration.kind != SymbolKind.Component) {
		throw RenameRefused("`${declaration.text}` is declared in a Kotlin file, which a Kotlin tool renames")
	}
	if (declaration.kind == SymbolKind.Import && declaration.target == null) {
		val content = declaration.file.content
		val line = content.substring(content.lastIndexOf('\n', declaration.name.start) + 1, declaration.name.end)
		if (" as " !in line) throw RenameRefused("`${declaration.text}` comes from a library, import it `as` another name to rename it here")
	}
	return occurrence to declaration
}

/** The name a rename at [offset] replaces, or why there is none. */
fun prepareRename(index: FileIndex, project: Project, offset: Int): Pair<Span, String> {
	val (occurrence, declaration) = target(index, project, offset)
	val written = index.file.content.substring(occurrence.span.start, occurrence.span.end)
	return occurrence.span to if (occurrence.form == Form.ChangeCallback) declaration.text else written
}

private fun check(declaration: Declaration, newName: String, project: Project) {
	fun refuse(reason: String): Nothing = throw RenameRefused(reason)
	if (declaration.kind == SymbolKind.StyleClass) {
		if (!CLASS_NAME.matches(newName)) refuse("`$newName` isn't a class name")
		return
	}
	if (!IDENTIFIER.matches(newName) || newName in HARD_KEYWORDS || newName == "_") refuse("`$newName` isn't a Kotlin identifier")
	when (declaration.kind) {
		SymbolKind.Component -> {
			if (!newName.first().isUpperCase()) refuse("A component is named in upper case, `$newName` would be an element or a variable")
			if (newName in RESERVED_NAMES) refuse("`$newName` is reserved by the runtime")
			val packageName = declaration.file.source.packageName
			if (project.components.any { it.name == newName && it.source.packageName == packageName }) refuse("`$newName` is a component of this package already")
		}
		SymbolKind.Prop -> {
			val component = project.componentOf(declaration.file.key)
			if (component?.prop(newName) != null) refuse("`<${component.name}>` has a prop `$newName` already")
		}
		else -> Unit
	}
	if ((declaration.kind == SymbolKind.LocalMarkup || declaration.kind == SymbolKind.Prop) && newName in BLOCK_NAMES) refuse("`@$newName` is a block")
}

/** What a rename writes in place of [occurrence], or null when it keeps what it writes: an alias keeps its own name. */
private fun replacement(content: String, occurrence: Occurrence, old: String, newName: String): Replacement? {
	val written = content.substring(occurrence.span.start, occurrence.span.end)
	return when (val form = occurrence.form) {
		is Form.Shorthand -> {
			/** The `{value}` names both: renaming one of the two spells out both. */
			val value = if (form.namesAttribute) form.value else form.value.removeSuffix(old) + newName
			val attribute = if (form.namesAttribute) newName else form.attribute
			val short = value.substringAfterLast("::").trim() == attribute
			Replacement(form.whole, if (short) "{$value}" else "$attribute={$value}")
		}
		Form.ChangeCallback -> Replacement(occurrence.span, changeCallback(newName))
		Form.Plain, Form.Declaration -> Replacement(occurrence.span, newName).takeIf { written == old }
	}
}

private fun apply(content: String, replacements: List<Replacement>) = replacements.sortedByDescending { it.span.start }
	.fold(content) { text, replacement -> text.replaceRange(replacement.span.start, replacement.span.end, replacement.text) }

/**
 * The names of [index] as what each one stands for, in order: the file that declares it and the rank of the declaration there. Two readings of a file
 * give the same list when every name stands for the same thing.
 */
private fun resolution(index: FileIndex): List<String> {
	val ordered = index.occurrences.sortedWith(compareBy<Occurrence> { it.span.start }.thenBy { (it.form as? Form.Shorthand)?.namesAttribute != true })
	/** The declarations of the file move with its edits, so they are told apart by their order. */
	val own = index.declarations.keys.filterIsInstance<SymbolId.Declared>().map { it.offset }.sorted()
	return ordered.map { occurrence ->
		when (val symbol = occurrence.symbol) {
			is SymbolId.OfComponent -> "${symbol.file} component"
			is SymbolId.OfProp -> "${symbol.file} prop ${index.project.componentOf(symbol.file)?.props?.indexOfFirst { it.name == symbol.name }}"
			is SymbolId.Declared -> "${symbol.file} declared ${if (symbol.file == index.file.key) own.indexOf(symbol.offset) else symbol.offset}"
			is SymbolId.OfStyleClass -> "${symbol.file} class ${ordered.indexOfFirst { it.symbol == symbol }}"
		}
	}
}

/**
 * Renames what is at [offset] to [newName] in the [indexes] of every file that can name it. [reread] reads the files again with new sources, by file key,
 * to check that every name of the touched files still stands for the same thing: a rename that would capture or lose a name is refused.
 */
fun rename(
	index: FileIndex,
	offset: Int,
	newName: String,
	indexes: Sequence<FileIndex>,
	reread: (Map<String, LitheSource>) -> (String) -> FileIndex,
): Renaming {
	val (_, declaration) = target(index, index.project, offset)
	val old = declaration.text
	if (newName == old) return Renaming(emptyList(), null)
	check(declaration, newName, index.project)

	val changed = ArrayList<Pair<FileIndex, List<Replacement>>>()
	for (file in indexes) {
		val uses = file.occurrences.filter { it.symbol == declaration.id }
		val replacements = uses.mapNotNull { replacement(file.file.content, it, old, newName) }.distinctBy { it.span }
		if (replacements.isNotEmpty()) changed += file to replacements
	}
	if (declaration.kind == SymbolKind.StyleClass) checkClass(index, declaration)

	val sources = changed.associate { (file, replacements) ->
		val source = file.file.source
		val renamed = declaration.kind == SymbolKind.Component && file.file.key == declaration.file.key
		val path = if (renamed) source.path.substringBeforeLast(old) + "$newName.lithe" else source.path
		file.file.key to LitheSource(path, apply(file.file.content, replacements))
	}.toMutableMap()
	/** A component nothing names still changes its name. */
	if (declaration.kind == SymbolKind.Component && declaration.file.key !in sources) {
		val source = declaration.file.source
		sources[declaration.file.key] = LitheSource(source.path.substringBeforeLast(old) + "$newName.lithe", source.content)
	}

	val after = reread(sources)
	for ((file, _) in changed) {
		if (resolution(file) != resolution(after(file.file.key))) {
			throw RenameRefused("Renaming `$old` to `$newName` would change what other names of `${file.file.source.path}` stand for")
		}
	}

	val files = changed.map { (file, replacements) -> FileReplacements(file.file, replacements) }
	return Renaming(files, declaration.file.takeIf { declaration.kind == SymbolKind.Component }?.let { it to "$newName.lithe" })
}

/** The classes of a style block are renamed where Lithe sees them, which a global one and a name written as a value escape. */
private fun checkClass(index: FileIndex, declaration: Declaration) {
	val content = index.file.content
	val tree = index.file.source.tree
	val global = tree.styles.filter { it.global }.any { declaration.name.start in it.content.start..it.content.end }
	if (global) throw RenameRefused("`.${declaration.text}` is a global class, which other files may use")
	val known = index.occurrences.filter { it.symbol == declaration.id }.map { it.span }
	val word = Regex("(?<![\\w\\x{80}-\\x{10FFFF}-])${Regex.escape(declaration.text)}(?![\\w\\x{80}-\\x{10FFFF}-])")
	val missed = index.tokens.filter { it.type == TokenType.Text }.any { string ->
		word.findAll(content.substring(string.span.start, string.span.end)).any {
			Span(string.span.start + it.range.first, string.span.start + it.range.last + 1) !in known
		}
	}
	if (missed) throw RenameRefused("`${declaration.text}` also appears in a Kotlin string, rename it by hand")
}
