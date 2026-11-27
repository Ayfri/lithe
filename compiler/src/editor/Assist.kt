package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.ATTRIBUTES
import io.github.ayfri.lithe.compiler.DomTypes
import io.github.ayfri.lithe.compiler.GLOBAL_ATTRIBUTES
import io.github.ayfri.lithe.compiler.HTML_ELEMENTS
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.Span
import io.github.ayfri.lithe.compiler.VOID_ELEMENTS
import io.github.ayfri.lithe.compiler.isComposableType
import io.github.ayfri.lithe.compiler.isMarkupType
import io.github.ayfri.lithe.compiler.resolveComponent
import io.github.ayfri.lithe.compiler.restProp

enum class SuggestionKind { Element, Component, Prop, Attribute, Event, Block, Markup }

/**
 * A completion: [insert] replaces [replace], as a snippet where `$0` is the cursor. [addImport] is the line to add at [importAt] for a component that
 * isn't in scope.
 */
class Suggestion(
	val label: String,
	val kind: SuggestionKind,
	val replace: Span,
	val insert: String = label,
	val detail: String? = null,
	val addImport: String? = null,
	val importAt: Int = 0,
)

/** A place in a file of the workspace. */
class Target(val source: LitheSource, val span: Span)

/** What an editor shows about the [span] under the cursor, [markdown]. */
class Hover(val span: Span, val markdown: String)

private val BLOCKS = listOf(
	"if" to "if (\$0) { }", "else" to "else { \$0 }", "for" to "for (\$0 in items, key = ) { }", "when" to "when (\$0) { }", "key" to "key(\$0) { }",
	"await" to "await (\$0) { } @pending { } @catch (e) { }", "pending" to "pending { \$0 }", "catch" to "catch (e) { \$0 }",
	"val" to "val \$0 = ", "fun" to "fun \$0() { }", "html" to "html(\$0)", "raw" to "raw { \$0 }",
)

private val DIRECTIVES = listOf("@ref" to "@ref={\$0}", "@mount" to "@mount={ \$0 }", "@raw" to "@raw")

private val SCRIPT_OPEN = Regex("<script\\s+kotlin\\s*>[ \\t]*\\n?")
private val IMPORT_LINE = Regex("(?m)^[ \\t]*import[ \\t].*\\n")

/** What can be written at [offset] of [source], [components] being the ones of the workspace. */
fun complete(source: LitheSource, offset: Int, components: List<Component>): List<Suggestion> = when (val context = cursorContext(source, offset)) {
	null -> emptyList()
	is CursorContext.TagName -> tags(source, context, components)
	is CursorContext.AttributeName -> attributes(source, context, components)
	is CursorContext.BlockName -> BLOCKS.map { (name, snippet) -> Suggestion("@$name", SuggestionKind.Block, context.replace, snippet) } +
		markupNames(source).map { Suggestion("@$it", SuggestionKind.Markup, context.replace, "$it(\$0)") }
}

/** The component a tag [name] of [source] calls. */
private fun componentOf(source: LitheSource, name: String, components: List<Component>): Component? {
	if (name.firstOrNull()?.isUpperCase() != true) return null
	val known = components.associateBy { it.qualifiedName }
	return resolveComponent(name, parsed(source).imports, source.packageName, known.keys)?.let(known::get)
}

/** The names of the markup of the file that `@name()` or a tag renders: `@fun`s and names with a markup type. */
private fun markupNames(source: LitheSource): List<String> {
	val functions = Regex("@fun\\s+([A-Za-z_]\\w*)").findAll(source.content).map { it.groupValues[1] }
	val props = parsed(source).props.filter { isMarkupType(it.type.code) || isComposableType(it.type.code) }.map { it.name }
	return (functions + props).distinct().toList()
}

private fun tags(source: LitheSource, context: CursorContext.TagName, components: List<Component>): List<Suggestion> {
	context.closing?.let { return listOf(Suggestion(it, SuggestionKind.Element, context.replace, "$it>")) }
	val imports = parsed(source).imports
	val known = components.mapTo(HashSet()) { it.qualifiedName }
	val ofComponents = components.filter { it.source.content != source.content }.map { component ->
		val inScope = resolveComponent(component.name, imports, source.packageName, known) == component.qualifiedName
		/** A name another import takes can't be imported again. */
		val line = if (inScope || imports.any { it.simpleName == component.name }) null else "import ${component.qualifiedName}"
		val (text, at) = line?.let { importEdit(source.content, it) } ?: (null to 0)
		Suggestion(component.name, SuggestionKind.Component, context.replace, detail = component.signature, addImport = text, importAt = at)
	}
	val ofElements = HTML_ELEMENTS.map { Suggestion(it, SuggestionKind.Element, context.replace, detail = if (it in VOID_ELEMENTS) "void element" else null) }
	return ofComponents + ofElements + markupNames(source).filter { it !in HTML_ELEMENTS }.map { Suggestion(it, SuggestionKind.Markup, context.replace) }
}

/** The text that imports [line] and where it goes: after the last import, at the start of the script, or in a new script block. */
private fun importEdit(content: String, line: String): Pair<String, Int> {
	val script = SCRIPT_OPEN.find(content) ?: return "<script kotlin>\n\t$line\n</script>\n\n" to 0
	val last = IMPORT_LINE.findAll(content, script.range.last + 1).lastOrNull()
	return "\t$line\n" to (last?.range?.last ?: script.range.last) + 1
}

private fun attributes(source: LitheSource, context: CursorContext.AttributeName, components: List<Component>): List<Suggestion> {
	fun MutableList<Suggestion>.suggest(name: String, kind: SuggestionKind, insert: String = name, detail: String? = null) {
		if (name !in context.present) add(Suggestion(name, kind, context.replace, insert, detail))
	}

	return buildList {
		val component = componentOf(source, context.tag, components)
		if (component != null) {
			for (prop in component.props.filterNot { it.rest }) suggest(prop.name, SuggestionKind.Prop, "${prop.name}={\$0}", prop.type.code)
			val rest = component.props.firstOrNull { it.rest }?.let(::restProp) ?: return@buildList
			for (name in rest.tags.flatMap { ATTRIBUTES[it].orEmpty() }.distinct() + GLOBAL_ATTRIBUTES) {
				if (component.props.none { it.name == name }) suggest(name, SuggestionKind.Attribute)
			}
			for (event in DomTypes.events) suggest("@$event", SuggestionKind.Event, "@$event={\$0}", DomTypes.event(event))
		} else if (context.tag.first().isLowerCase()) {
			for (name in ATTRIBUTES[context.tag].orEmpty()) suggest(name, SuggestionKind.Attribute, detail = "<${context.tag}>")
			for (name in GLOBAL_ATTRIBUTES) suggest(name, SuggestionKind.Attribute)
			for ((name, snippet) in DIRECTIVES) suggest(name, SuggestionKind.Block, snippet)
			for (event in DomTypes.events) suggest("@$event", SuggestionKind.Event, "@$event={\$0}", DomTypes.event(event))
		}
	}
}

/** The name under [offset], `-`, `:` and a leading `@` included. */
private fun wordAt(content: String, offset: Int): Span? {
	fun part(char: Char) = char.isLetterOrDigit() || char == '_' || char == '-' || char == ':'
	var start = offset
	while (start > 0 && part(content[start - 1])) start--
	var end = offset
	while (end < content.length && part(content[end])) end++
	return if (start == end) null else Span(start, end)
}

/** What the name under [offset] stands for: a component for a tag, a prop for an attribute of a component, or markup declared in the file. */
fun definition(source: LitheSource, offset: Int, components: List<Component>): Target? {
	val content = source.content
	val word = wordAt(content, offset) ?: return null
	val name = content.substring(word.start, word.end)
	val previous = content.getOrNull(word.start - 1)
	val tag = previous == '<' || previous == '/' && content.getOrNull(word.start - 2) == '<'
	if (tag) {
		componentOf(source, name, components)?.let { return Target(it.source, Span(0, 0)) }
		return declaration(source, name)
	}
	if (previous == '@') return declaration(source, name)
	val open = openTag(content, word.start)?.takeUnless { it.inValue } ?: return null
	val component = componentOf(source, open.name, components) ?: return null
	val prop = component.props.firstOrNull { it.name == name } ?: return null
	return Target(component.source, prop.span)
}

/** Where the file declares markup called [name]: a `@fun`, a prop or a declaration. */
private fun declaration(source: LitheSource, name: String): Target? {
	val escaped = Regex.escape(name)
	val match = Regex("(?:@fun|\\bprop\\s+(?:val|var)|@val|\\b(?:val|var|fun))\\s+($escaped)\\b").find(source.content) ?: return null
	val range = match.groups[1]!!.range
	return Target(source, Span(range.first, range.last + 1))
}

/** The signature of a component, the declaration of a prop given to one, or the event type of a listener. */
fun hover(source: LitheSource, offset: Int, components: List<Component>): Hover? {
	val content = source.content
	if (inRawBlock(content, offset)) return null
	val word = wordAt(content, offset) ?: return null
	val name = content.substring(word.start, word.end)
	val previous = content.getOrNull(word.start - 1)
	if (previous == '<' || previous == '/') {
		val component = componentOf(source, name, components) ?: return null
		return Hover(word, "```kotlin\n${component.signature}\n```\n`${component.qualifiedName}`")
	}
	val open = openTag(content, word.start)?.takeUnless { it.inValue } ?: return null
	val component = componentOf(source, open.name, components)
	val prop = component?.props?.firstOrNull { it.name == name }
	if (prop != null) {
		val declaration = component.source.content.substring(prop.span.start, prop.span.end).trim()
		return Hover(word, "```kotlin\n$declaration\n```\nProp of `<${component.name}>`")
	}
	val rest = component?.props?.firstOrNull { it.rest }?.let(::restProp)
	if (previous == '@' && name in DomTypes.events) {
		val element = rest?.element ?: if (component == null) DomTypes.element(open.name) else return null
		return Hover(Span(word.start - 1, word.end), "`@$name`: `${DomTypes.event(name)}` on `$element`")
	}
	return rest?.takeIf { it.takes(name) }?.let { Hover(word, "Attribute of ${it.described}, given to the `*${it.name}` of `<${component.name}>`") }
}
