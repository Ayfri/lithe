package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.ATTRIBUTES
import io.github.ayfri.lithe.compiler.DomTypes
import io.github.ayfri.lithe.compiler.GLOBAL_ATTRIBUTES
import io.github.ayfri.lithe.compiler.HTML_ELEMENTS
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.RestProp
import io.github.ayfri.lithe.compiler.Span
import io.github.ayfri.lithe.compiler.VOID_ELEMENTS
import io.github.ayfri.lithe.compiler.isComposableType
import io.github.ayfri.lithe.compiler.isMarkupType
import io.github.ayfri.lithe.compiler.resolveComponent
import io.github.ayfri.lithe.compiler.restProp

enum class SuggestionKind {
	Element, Component, Prop, Attribute, Event, Block, Markup, Variable, Value, Function, Class, Parameter, Import, AttributeValue, StyleClass,
}

/**
 * A completion: [insert] replaces [replace], as a snippet where `$0` is the cursor. [addImport] is the line to add at [importAt] for a component that
 * isn't in scope, and [documentation] the Markdown that describes it.
 */
class Suggestion(
	val label: String,
	val kind: SuggestionKind,
	val replace: Span,
	val insert: String = label,
	val detail: String? = null,
	val addImport: String? = null,
	val importAt: Int = 0,
	val documentation: String? = null,
)

/** What an editor shows about the [span] under the cursor, [markdown]. */
class Hover(val span: Span, val markdown: String)

private val SCRIPT_OPEN = Regex("<script\\s+kotlin\\s*>[ \\t]*\\n?")
private val IMPORT_LINE = Regex("(?m)^[ \\t]*import[ \\t].*\\n")

/** What can be written at [offset] of the file. */
fun complete(index: FileIndex, project: Project, offset: Int): List<Suggestion> {
	val source = index.file.source
	return when (val context = cursorContext(source, offset)) {
		null -> emptyList()
		is CursorContext.TagName -> tags(index, project, context)
		is CursorContext.AttributeName -> attributes(index, project, context)
		is CursorContext.BlockName -> Block.entries.map {
			Suggestion("@${it.word}", SuggestionKind.Block, context.replace, it.snippet, it.usage, documentation = it.description)
		} + renderable(index, project, offset).map { Suggestion("@${it.text}", SuggestionKind.Markup, context.replace, "${it.text}(\$0)", describe(it)) }
		is CursorContext.AttributeValue -> ATTRIBUTE_VALUES["${context.tag} ${context.attribute}"].orEmpty()
			.ifEmpty { ATTRIBUTE_VALUES["* ${context.attribute}"].orEmpty() }
			.map { Suggestion(it, SuggestionKind.AttributeValue, context.replace) }
		is CursorContext.ClassName -> index.declarations.values.filter { it.kind == SymbolKind.StyleClass }
			.map { Suggestion(it.text, SuggestionKind.StyleClass, context.replace, detail = "style") }
		is CursorContext.ImportPath -> imports(source, project, context)
		is CursorContext.Expression -> {
			/** A `{` still open ends the parse there, so the names around the cursor are read with it closed. */
			val readable = if (!context.open) index else index(
				EditorFile(index.file.key, LitheSource(source.path, source.content.substring(0, offset) + "}" + source.content.substring(offset))),
				project,
			)
			names(readable, project, offset, context.replace)
		}
	}
}

private fun names(index: FileIndex, project: Project, offset: Int, replace: Span): List<Suggestion> =
	index.visibleAt(offset).mapNotNull { name ->
		val declaration = index.declaration(name.symbol, project) ?: return@mapNotNull null
		val target = declaration.target?.let { index.declaration(it, project) } ?: declaration
		val kind = when (target.kind) {
			SymbolKind.Component -> SuggestionKind.Component
			SymbolKind.Prop -> SuggestionKind.Prop
			SymbolKind.Variable -> SuggestionKind.Variable
			SymbolKind.Value, SymbolKind.EnumEntry -> SuggestionKind.Value
			SymbolKind.Function -> SuggestionKind.Function
			SymbolKind.LocalMarkup -> SuggestionKind.Markup
			SymbolKind.Class, SymbolKind.Interface, SymbolKind.Object, SymbolKind.TypeAlias -> SuggestionKind.Class
			SymbolKind.Parameter -> SuggestionKind.Parameter
			SymbolKind.Import -> SuggestionKind.Import
			SymbolKind.StyleClass -> return@mapNotNull null
		}
		Suggestion(name.text, kind, replace, detail = describe(target), documentation = documentation(target))
	}

/** The names `@name()` renders at [offset]: the `@fun`s and the props with a markup type. */
private fun renderable(index: FileIndex, project: Project, offset: Int): List<Declaration> = index.visibleAt(offset).mapNotNull { name ->
	val declaration = index.declaration(name.symbol, project) ?: return@mapNotNull null
	val prop = (declaration.id as? SymbolId.OfProp)?.let { project.componentOf(it.file)?.prop(it.name) }
		?: (declaration.id as? SymbolId.OfProp)?.let { id -> Component(index.file).takeIf { index.file.key == id.file }?.prop(id.name) }
	declaration.takeIf { it.kind == SymbolKind.LocalMarkup || prop != null && (isMarkupType(prop.type.code) || isComposableType(prop.type.code)) }
}

private fun tags(index: FileIndex, project: Project, context: CursorContext.TagName): List<Suggestion> {
	context.closing?.let { return listOf(Suggestion(it, SuggestionKind.Element, context.replace, "$it>")) }
	val source = index.file.source
	val imports = parsed(source).imports
	val known = project.componentsByName.keys
	val components = project.components.filter { it.file.key != index.file.key }.map { component ->
		val inScope = resolveComponent(component.name, imports, source.packageName, known) == component.qualifiedName
		/** A name another import takes can't be imported again. */
		val line = if (inScope || imports.any { it.simpleName == component.name }) null else "import ${component.qualifiedName}"
		val (text, at) = line?.let { importEdit(source.content, it) } ?: (null to 0)
		Suggestion(
			component.name, SuggestionKind.Component, context.replace, detail = component.signature, addImport = text, importAt = at,
			documentation = documentation(component.declaration),
		)
	}
	val elements = HTML_ELEMENTS.map {
		val detail = if (it in VOID_ELEMENTS) "void element" else null
		Suggestion(it, SuggestionKind.Element, context.replace, detail = detail, documentation = elementDocumentation(it))
	}
	val local = renderable(index, project, context.replace.start).filter { it.text !in HTML_ELEMENTS }
		.map { Suggestion(it.text, SuggestionKind.Markup, context.replace, detail = describe(it)) }
	return components + elements + local
}

/** The text that imports [line] and where it goes: after the last import, at the start of the script, or in a new script block. */
internal fun importEdit(content: String, line: String): Pair<String, Int> {
	val script = SCRIPT_OPEN.find(content) ?: return "<script kotlin>\n\t$line\n</script>\n\n" to 0
	val last = IMPORT_LINE.findAll(content, script.range.last + 1).lastOrNull()
	return "\t$line\n" to (last?.range?.last ?: script.range.last) + 1
}

private fun imports(source: LitheSource, project: Project, context: CursorContext.ImportPath): List<Suggestion> {
	val written = parsed(source).imports.map { it.code.code.removePrefix("import").trim() }.toSet()
	val components = project.components.filter { it.source.packageName != source.packageName && it.source.packageName.isNotEmpty() }
		.map { Suggestion(it.qualifiedName, SuggestionKind.Component, context.replace, detail = it.signature) }
	val kotlin = project.kotlinByName.filterKeys { '.' in it }
		.map { (name, declaration) -> Suggestion(name, SuggestionKind.Class, context.replace, detail = describe(declaration)) }
	return (components + kotlin).filter { it.label !in written }
}

private fun attributes(index: FileIndex, project: Project, context: CursorContext.AttributeName): List<Suggestion> {
	fun MutableList<Suggestion>.suggest(name: String, kind: SuggestionKind, insert: String = name, detail: String? = null, documentation: String? = null) {
		if (name !in context.present) add(Suggestion(name, kind, context.replace, insert, detail, documentation = documentation))
	}

	fun MutableList<Suggestion>.events(element: String) {
		for (event in DomTypes.events) {
			suggest("@$event", SuggestionKind.Event, "@$event={\$0}", DomTypes.event(event), "`${DomTypes.event(event)}` on `$element`\n\n${eventDocumentation(event)}")
		}
	}

	return buildList {
		val component = componentOf(index.file.source, context.tag, project)
		if (component != null) {
			for (prop in component.propDeclarations) {
				val declared = component.prop(prop.text) ?: continue
				if (declared.rest) continue
				suggest(prop.text, SuggestionKind.Prop, "${prop.text}={\$0}", declared.type.code, documentation(prop))
				if (declared.mutable) suggest("{::${prop.text}}", SuggestionKind.Prop, "{::\$0${prop.text}}", "binds `${prop.text}`")
			}
			val rest = component.props.firstOrNull { it.rest }?.let(::restProp) ?: return@buildList
			for (name in rest.tags.flatMap { ATTRIBUTES[it].orEmpty() }.distinct() + GLOBAL_ATTRIBUTES) {
				if (component.prop(name) == null) suggest(name, SuggestionKind.Attribute, documentation = restDocumentation(rest, name, component))
			}
			events(rest.element)
		} else if (context.tag.first().isLowerCase()) {
			for (name in ATTRIBUTES[context.tag].orEmpty()) {
				suggest(name, SuggestionKind.Attribute, detail = "<${context.tag}>", documentation = attributeDocumentation(name, context.tag, global = false))
			}
			for (name in GLOBAL_ATTRIBUTES) suggest(name, SuggestionKind.Attribute, documentation = attributeDocumentation(name, context.tag, global = true))
			for (directive in Directive.entries) suggest(directive.word, SuggestionKind.Block, directive.snippet, documentation = directive.description)
			events(DomTypes.element(context.tag))
		}
	}
}

/** The component a tag [name] of [source] calls. */
internal fun componentOf(source: LitheSource, name: String, project: Project): Component? {
	if (name.firstOrNull()?.isUpperCase() != true) return null
	return resolveComponent(name, parsed(source).imports, source.packageName, project.componentsByName.keys)?.let(project.componentsByName::get)
}

/** One line about [declaration]: how it is written. */
internal fun describe(declaration: Declaration): String = when (declaration.kind) {
	SymbolKind.Component -> declaration.file.source.componentName
	SymbolKind.StyleClass -> ".${declaration.text}"
	else -> {
		val content = declaration.file.content
		val start = content.lastIndexOf('\n', declaration.full.start).let { if (declaration.full.start == declaration.name.start) it + 1 else declaration.full.start }
		val end = content.indexOf('\n', start).let { if (it < 0) content.length else it }
		content.substring(start, end).trim().removeSuffix("{").trim()
	}
}

private val DOC_COMMENT = Regex("(?:/\\*\\*((?:(?!\\*/)[\\s\\S])*)\\*/|<!--((?:(?!-->)[\\s\\S])*)-->)\\s*$")

/** The documentation comment written just before [offset]: a `/** */` of the script or an HTML comment of the markup. */
private fun commentBefore(content: String, offset: Int): String? {
	val line = content.lastIndexOf('\n', maxOf(0, offset - 1)) + 1
	val before = content.substring(0, if (content.substring(line, offset).isBlank()) offset else line)
	val match = DOC_COMMENT.find(before) ?: return null
	val text = match.groups[1]?.value ?: match.groups[2]?.value ?: return null
	return text.lines().joinToString("\n") { it.trim().removePrefix("*").trim() }.trim().ifEmpty { null }
}

private val KINDS = mapOf(
	SymbolKind.Prop to "Prop", SymbolKind.Variable to "Variable", SymbolKind.Value to "Value", SymbolKind.Function to "Function",
	SymbolKind.Class to "Class", SymbolKind.Interface to "Interface", SymbolKind.Object to "Object", SymbolKind.TypeAlias to "Type alias",
	SymbolKind.EnumEntry to "Enum entry", SymbolKind.Parameter to "Parameter", SymbolKind.LocalMarkup to "Local markup", SymbolKind.Import to "Import",
	SymbolKind.StyleClass to "Class of the styles",
)

/** The Markdown about [declaration]: its code, where it comes from and the comment written above it. */
internal fun documentation(declaration: Declaration): String {
	val content = declaration.file.content
	val comment: String?
	val body = when (declaration.kind) {
		SymbolKind.Component -> {
			val component = Component(declaration.file)
			comment = commentBefore(content, content.indexOf("<script").takeIf { it >= 0 } ?: 0)
				?: Regex("^\\s*<!--((?:(?!-->)[\\s\\S])*)-->").find(content)?.groupValues?.get(1)?.trim()
			"```kotlin\n${component.signature}\n```\nComponent `${component.qualifiedName}`"
		}
		SymbolKind.StyleClass -> {
			comment = null
			val start = content.lastIndexOf('\n', declaration.name.start) + 1
			val end = content.indexOf('}', declaration.name.end).let { if (it < 0) content.length else it + 1 }
			"```css\n${content.substring(start, end).trimIndent()}\n```\n${KINDS[declaration.kind]}"
		}
		else -> {
			comment = commentBefore(content, declaration.full.start)
			val code = if (declaration.full == declaration.name) describe(declaration)
			else content.substring(declaration.full.start, declaration.full.end).lines().let { lines ->
				val shown = if (lines.size > 8) lines.take(8) + "…" else lines
				shown.joinToString("\n").replace("\n\t", "\n")
			}
			val owner = if (declaration.kind == SymbolKind.Prop) " of `<${declaration.file.source.componentName}>`" else ""
			val follows = if (declaration.reactive && declaration.kind != SymbolKind.Prop) ", which the page follows" else ""
			"```kotlin\n$code\n```\n${KINDS.getValue(declaration.kind)}$owner$follows"
		}
	}
	return if (comment == null) body else "$body\n\n$comment"
}

private fun restDocumentation(rest: RestProp, name: String, component: Component) =
	"Attribute of ${rest.described}, given to the `*${rest.name}` of `<${component.name}>`\n\n" +
		attributeDocumentation(name, rest.tags.firstOrNull(), global = name in GLOBAL_ATTRIBUTES)

/** The declaration of the name at [offset], or what the HTML and the blocks there are. */
fun hover(index: FileIndex, project: Project, offset: Int): Hover? {
	val source = index.file.source
	val content = source.content
	val occurrence = index.symbolAt(offset, project)
	if (occurrence != null) {
		val declaration = index.declaration(occurrence.symbol, project) ?: return null
		val target = declaration.target?.let { index.declaration(it, project) } ?: declaration
		return Hover(occurrence.span, documentation(target))
	}
	if (inRawBlock(content, offset)) return null
	val word = wordAt(content, offset) ?: return null
	val name = content.substring(word.start, word.end)
	val previous = content.getOrNull(word.start - 1)
	if (previous == '@') {
		val span = Span(word.start - 1, word.end)
		Block.entries.firstOrNull { it.word == name }?.let { return Hover(span, "```html\n${it.usage}\n```\n${it.description}") }
		Directive.entries.firstOrNull { it.word == "@$name" }?.let { return Hover(span, "`${it.word}`: ${it.description}") }
	}
	if (previous == '<' || previous == '/' && content.getOrNull(word.start - 2) == '<') {
		return elementDocumentation(name)?.let { Hover(word, it) }
	}
	val open = openTag(content, word.start)?.takeUnless { it.inValue } ?: return null
	val component = componentOf(source, open.name, project)
	val rest = component?.props?.firstOrNull { it.rest }?.let(::restProp)
	if (previous == '@' && name in DomTypes.events) {
		val element = rest?.element ?: if (component == null) DomTypes.element(open.name) else return null
		return Hover(Span(word.start - 1, word.end), "`@$name`: `${DomTypes.event(name)}` on `$element`\n\n${eventDocumentation(name)}")
	}
	if (component != null) return rest?.takeIf { it.takes(name) }?.let { Hover(word, restDocumentation(it, name, component)) }
	val global = name in GLOBAL_ATTRIBUTES
	if (!global && name !in ATTRIBUTES[open.name].orEmpty()) return null
	return Hover(word, attributeDocumentation(name, open.name, global))
}

/** The name under [offset], `-` and `:` included. */
private fun wordAt(content: String, offset: Int): Span? {
	fun part(char: Char) = char.isLetterOrDigit() || char == '_' || char == '-' || char == ':'
	var start = offset
	while (start > 0 && part(content[start - 1])) start--
	var end = offset
	while (end < content.length && part(content[end])) end++
	return if (start == end) null else Span(start, end)
}
