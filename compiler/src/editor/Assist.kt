package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.*

enum class SuggestionKind {
	Element, Component, Prop, Attribute, Event, Block, Markup, Variable, Value, Function, Class, Parameter, Import, AttributeValue, StyleClass, Property,
}

/**
 * A completion: [insert] replaces [replace], as a snippet where `$0` is the cursor. [addImport] is the line to add at [importAt] for a component that
 * isn't in scope, and [documentation] the Markdown that describes it, written only for the completion the editor asks about: converting the
 * documentation of an IDE for every item of a list takes longer than making the list.
 */
class Suggestion(
	val label: String,
	val kind: SuggestionKind,
	val replace: Span,
	val insert: String = label,
	val detail: String? = null,
	val addImport: String? = null,
	val importAt: Int = 0,
	val documentation: (() -> String?)? = null,
)

/** What an editor shows about the [span] under the cursor, [markdown]. */
class Hover(val span: Span, val markdown: String)

private val SCRIPT_OPEN = Regex("<script\\s+kotlin\\s*>[ \\t]*\\n?")
private val IMPORT_LINE = Regex("(?m)^[ \\t]*import[ \\t].*\\n")

/** What can be written at [offset] of the file, described by [web] for what HTML and CSS have. */
fun complete(
	index: FileIndex,
	project: Project,
	offset: Int,
	web: WebDocumentation = WebDocumentation.None
): List<Suggestion> {
	val source = index.file.source
	return when (val context = cursorContext(source, offset)) {
		null -> emptyList()
		is CursorContext.TagName -> tags(index, project, context, web)
		is CursorContext.AttributeName -> attributes(index, project, context, web)
		/** Without the vendor-prefixed names, and the placeholder the documentation has for custom properties. */
		is CursorContext.Css -> web.cssNames(context.kind).filterNot { it.startsWith('-') }.map { name ->
			val insert = if (context.kind == CssKind.Property) "$name: \$0;" else name
			Suggestion(
				name,
				SuggestionKind.Property,
				context.replace,
				insert,
				documentation = { web.css(context.kind, name)?.markdown("CSS `$name`") })
		}

		is CursorContext.BlockName -> Block.entries.map {
			Suggestion(
				"@${it.word}",
				SuggestionKind.Block,
				context.replace,
				it.snippet,
				it.usage,
				documentation = { it.markdown })
		} + renderable(index, project, offset).map {
			Suggestion(
				"@${it.text}",
				SuggestionKind.Markup,
				context.replace,
				"${it.text}(\$0)",
				describe(it)
			)
		}

		is CursorContext.AttributeValue -> ATTRIBUTE_VALUES["${context.tag} ${context.attribute}"].orEmpty()
			.ifEmpty { ATTRIBUTE_VALUES["* ${context.attribute}"].orEmpty() }
			.map { Suggestion(it, SuggestionKind.AttributeValue, context.replace) }

		is CursorContext.ClassName -> index.declarations.values.filter { it.kind == SymbolKind.StyleClass }
			.map { Suggestion(it.text, SuggestionKind.StyleClass, context.replace, detail = "style") }

		is CursorContext.ImportPath -> imports(source, project, context)
		is CursorContext.Expression -> {
			/** A `{` still open ends the parse there, so the names around the cursor are read with it closed. */
			val readable = if (!context.open) index else index(
				EditorFile(
					index.file.key,
					LitheSource(
						source.path,
						source.content.substring(0, offset) + "}" + source.content.substring(offset)
					)
				),
				project,
			)
			if (context.member) members(readable, context.replace, web) else names(readable, project, offset, context.replace)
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
		Suggestion(name.text, kind, replace, detail = describe(target), documentation = { documentation(target) })
	}

/**
 * What a value takes after its `.` at [replace], when the file tells its type, see [receiverType]: the members and extensions a library documents, and
 * nothing otherwise, since a wrong list is worse than none.
 */
private fun members(index: FileIndex, replace: Span, web: WebDocumentation): List<Suggestion> {
	val receiver = receiverType(index, replace.start) ?: return emptyList()
	return web.members(receiver).distinctBy { it.name }.map { member ->
		Suggestion(
			member.name,
			if (member.function) SuggestionKind.Function else SuggestionKind.Property,
			replace,
			if (member.function) "${member.name}(\$0)" else member.name,
			member.signature,
			documentation = { web.member(receiver, member.name) },
		)
	}
}

/** The names `@name()` renders at [offset]: the `@fun`s and the props with a markup type. */
private fun renderable(index: FileIndex, project: Project, offset: Int): List<Declaration> =
	index.visibleAt(offset).mapNotNull { name ->
		val declaration = index.declaration(name.symbol, project) ?: return@mapNotNull null
		/** The file being read has its props even when it isn't one of the sources of the project. */
		val prop = (declaration.id as? SymbolId.OfProp)?.let { id ->
			(project.componentOf(id.file) ?: Component(index.file).takeIf { index.file.key == id.file })?.prop(id.name)
		}
		declaration.takeIf { it.kind == SymbolKind.LocalMarkup || prop != null && (isMarkupType(prop.type.code) || isComposableType(prop.type.code)) }
	}

private fun tags(
	index: FileIndex,
	project: Project,
	context: CursorContext.TagName,
	web: WebDocumentation
): List<Suggestion> {
	context.closing?.let { return listOf(Suggestion(it, SuggestionKind.Element, context.replace, "$it>")) }
	val source = index.file.source
	val imports = source.tree.imports
	val known = project.componentsByName.keys
	val components = project.components.filter { it.file.key != index.file.key }.map { component ->
		val inScope = resolveComponent(component.name, imports, source.packageName, known) == component.qualifiedName

		/** A name another import takes can't be imported again. */
		val line =
			if (inScope || imports.any { it.simpleName == component.name }) null else "import ${component.qualifiedName}"
		val (text, at) = line?.let { importEdit(source.content, it) } ?: (null to 0)
		Suggestion(
			component.name,
			SuggestionKind.Component,
			context.replace,
			detail = component.signature,
			addImport = text,
			importAt = at,
			documentation = { documentation(component.declaration) },
		)
	}
	val elements = HTML_ELEMENTS.map {
		val detail = if (it in VOID_ELEMENTS) "void element" else null
		Suggestion(it, SuggestionKind.Element, context.replace, detail = detail, documentation = { element(it, web) })
	}
	val local = renderable(index, project, context.replace.start).filter { it.text !in HTML_ELEMENTS }
		.map { Suggestion(it.text, SuggestionKind.Markup, context.replace, detail = describe(it)) }
	/** The blocks Lithe reads at the top level of a file, next to the HTML elements of the same names. */
	val blocks = listOf(
		Suggestion("script kotlin", SuggestionKind.Block, context.replace, "script kotlin>\n\t\$0\n</script>", "Kotlin of the component") { SCRIPT_DOCUMENTATION },
		Suggestion("style", SuggestionKind.Block, context.replace, "style>\n\t\$0\n</style>", "CSS of the component") { STYLE_DOCUMENTATION },
		Suggestion("style global", SuggestionKind.Block, context.replace, "style global>\n\t\$0\n</style>", "CSS of the page") { STYLE_DOCUMENTATION },
		Suggestion("page", SuggestionKind.Block, context.replace, "page \$0/>", "options of a Kobweb page") { PAGE_DOCUMENTATION },
	)
	return components + elements + local + blocks
}

/** The text that imports [line] and where it goes: after the last import, at the start of the script, or in a new script block. */
internal fun importEdit(content: String, line: String): Pair<String, Int> {
	val script = SCRIPT_OPEN.find(content) ?: return "<script kotlin>\n\t$line\n</script>\n\n" to 0
	val last = IMPORT_LINE.findAll(content, script.range.last + 1).lastOrNull()
	return "\t$line\n" to (last?.range?.last ?: script.range.last) + 1
}

private fun imports(source: LitheSource, project: Project, context: CursorContext.ImportPath): List<Suggestion> {
	val written = source.tree.imports.mapTo(HashSet()) { it.path }
	val components =
		project.components.filter { it.source.packageName != source.packageName && it.source.packageName.isNotEmpty() }
			.map { Suggestion(it.qualifiedName, SuggestionKind.Component, context.replace, detail = it.signature) }
	val kotlin = project.kotlinByName.filterKeys { '.' in it }
		.map { (name, declaration) ->
			Suggestion(
				name,
				SuggestionKind.Class,
				context.replace,
				detail = describe(declaration)
			)
		}
	return (components + kotlin).filter { it.label !in written }
}

private fun attributes(
	index: FileIndex,
	project: Project,
	context: CursorContext.AttributeName,
	web: WebDocumentation
): List<Suggestion> {
	fun MutableList<Suggestion>.suggest(
		name: String,
		kind: SuggestionKind,
		insert: String = name,
		detail: String? = null,
		documentation: (() -> String?)? = null,
	) {
		if (name !in context.present) add(
			Suggestion(
				name,
				kind,
				context.replace,
				insert,
				detail,
				documentation = documentation
			)
		)
	}

	fun MutableList<Suggestion>.events(element: String, tag: String?) {
		for (name in DomTypes.events) {
			suggest("on$name", SuggestionKind.Event, "on$name { \$0 }", DomTypes.event(name)) { event(name, element, tag, web) }
		}
	}

	return buildList {
		val component = componentOf(index.file.source, context.tag, project)
		if (context.tag == "page") for (option in PageOption.entries) suggest(option.word, SuggestionKind.Attribute, option.snippet, "page option") { option.description }
		else if (component != null) {
			for (prop in component.propDeclarations) {
				val declared = component.prop(prop.text) ?: continue
				if (declared.rest) continue
				suggest(
					prop.text,
					SuggestionKind.Prop,
					if (HANDLER_NAME.matches(prop.text) && "->" in declared.type.code) "${prop.text} { \$0 }" else "${prop.text}={\$0}",
					declared.type.code
				) { documentation(prop) }
				if (declared.mutable) suggest(
					"{::${prop.text}}",
					SuggestionKind.Prop,
					"{::\$0${prop.text}}",
					"binds `${prop.text}`"
				)
			}
			val rest = component.props.firstOrNull { it.rest }?.let(::restProp) ?: return@buildList
			for (name in rest.tags.flatMap { ATTRIBUTES[it].orEmpty() }.distinct() + GLOBAL_ATTRIBUTES) {
				if (component.prop(name) == null) suggest(name, SuggestionKind.Attribute) {
					restDocumentation(
						rest,
						name,
						component,
						web
					)
				}
			}
			events(rest.element, rest.tags.singleOrNull())
		} else if (context.tag.first().isLowerCase()) {
			for ((key, description) in BLOCK_ATTRIBUTES) {
				val (tag, name) = key.split(' ')
				if (tag == context.tag) suggest(name, SuggestionKind.Attribute, detail = "Lithe") { description }
			}
			for (name in ATTRIBUTES[context.tag].orEmpty()) {
				suggest(name, SuggestionKind.Attribute, detail = "<${context.tag}>") {
					attribute(
						name,
						context.tag,
						web
					)
				}
			}
			for (name in GLOBAL_ATTRIBUTES) suggest(name, SuggestionKind.Attribute) {
				attribute(
					name,
					context.tag,
					web
				)
			}
			if (context.tag == "input") for ((name, description) in BOUND_INPUT_ATTRIBUTES) suggest(name, SuggestionKind.Attribute, "$name={::\$0}", "binds") { description }
			for (directive in Directive.entries) suggest(
				directive.word,
				SuggestionKind.Block,
				directive.snippet
			) { directive.markdown }
			events(DomTypes.element(context.tag), context.tag)
		}
	}
}

/** The component a tag [name] of [source] calls. */
internal fun componentOf(source: LitheSource, name: String, project: Project): Component? {
	if (name.firstOrNull()?.isUpperCase() != true) return null
	return resolveComponent(
		name,
		source.tree.imports,
		source.packageName,
		project.componentsByName.keys
	)?.let(project.componentsByName::get)
}

/** One line about [declaration]: how it is written. */
internal fun describe(declaration: Declaration): String = when (declaration.kind) {
	SymbolKind.Component -> declaration.file.source.componentName
	SymbolKind.StyleClass -> ".${declaration.text}"
	else -> {
		val content = declaration.file.content
		val start = content.lastIndexOf('\n', declaration.full.start)
			.let { if (declaration.full.start == declaration.name.start) it + 1 else declaration.full.start }
		val end = content.indexOf('\n', start).let { if (it < 0) content.length else it }
		content.substring(start, end).trim().removeSuffix("{").trim()
	}
}

/** A documentation comment, which annotations may separate from its declaration. Their repeats are possessive, or a long one overflows the stack. */
private val DOC_COMMENT =
	Regex("(?:/\\*\\*((?:(?!\\*/)[\\s\\S])*)\\*/|<!--((?:(?!-->)[\\s\\S])*)-->)(?:\\s*@[\\w.:]+(?:\\((?:[^()]++|\\([^()]*+\\))*+\\))?)*+\\s*$")

/** The documentation comment written just before [offset]: a `/** */` of the script or an HTML comment of the markup. */
private fun commentBefore(content: String, offset: Int): String? {
	val line = content.lastIndexOf('\n', maxOf(0, offset - 1)) + 1
	val before = content.substring(0, if (content.substring(line, offset).isBlank()) offset else line)
	val match = DOC_COMMENT.find(before) ?: return null
	val text = match.groups[1]?.value ?: match.groups[2]?.value ?: return null
	return text.lines().joinToString("\n") { it.trim().removePrefix("*").trim() }.trim().ifEmpty { null }
}

/** The header of a function, without its body. */
private fun signature(declaration: Declaration): String {
	val content = declaration.file.content
	val start = content.lastIndexOf('\n', declaration.full.start) + 1
	var depth = 0
	var end = declaration.full.end
	for (index in declaration.name.end until declaration.full.end) {
		when (content[index]) {
			'(', '<' -> depth++
			')' -> depth--
			'>' -> if (content[index - 1] != '-') depth--
			'{', '=' -> if (depth == 0) {
				end = index
				break
			}
		}
	}
	return content.substring(start, end).trim()
}

private val KINDS = mapOf(
	SymbolKind.Prop to "Prop",
	SymbolKind.Variable to "Variable",
	SymbolKind.Value to "Value",
	SymbolKind.Function to "Function",
	SymbolKind.Class to "Class",
	SymbolKind.Interface to "Interface",
	SymbolKind.Object to "Object",
	SymbolKind.TypeAlias to "Type alias",
	SymbolKind.EnumEntry to "Enum entry",
	SymbolKind.Parameter to "Parameter",
	SymbolKind.LocalMarkup to "Local markup",
	SymbolKind.Import to "Import",
	SymbolKind.StyleClass to "Class of the styles",
)

/** The Markdown about [declaration]: its code, where it comes from and the comment written above it. */
internal fun documentation(declaration: Declaration): String {
	val content = declaration.file.content
	val comment: String?
	val body = when (declaration.kind) {
		SymbolKind.Component -> {
			val component = Component(declaration.file)
			val described = commentBefore(content, content.indexOf("<script").takeIf { it >= 0 } ?: 0)
				?: Regex("^\\s*<!--((?:(?!-->)[\\s\\S])*)-->").find(content)?.groupValues?.get(1)?.trim()
			comment = null
			/** The props as they are written, each under its own doc comment, like the parameters of a signature, whose types an editor can link. */
			val props = component.props.joinToString("\n") { prop ->
				val written = content.substring(prop.span.start, prop.span.end).trim()
				commentBefore(content, prop.span.start)?.let { "/** ${it.replace("\n", " ")} */\n$written" } ?: written
			}
			listOfNotNull(
				if (props.isEmpty()) null else "```kotlin\n$props\n```",
				described,
				"Component `${component.qualifiedName}`, see [component files]($DOCS/components/files#props)",
			).joinToString("\n\n")
		}

		SymbolKind.StyleClass -> {
			comment = null
			val start = content.lastIndexOf('\n', declaration.name.start) + 1
			/** The rule ends at the brace that closes its own, past the ones of a `${...}` of Kotlin inside it. */
			var depth = 0
			val opening = content.indexOf('{', declaration.name.end).takeIf { it >= 0 } ?: content.length
			val end = (opening..<content.length).firstOrNull { index ->
				when (content[index]) {
					'{' -> depth++
					'}' -> depth--
				}
				depth == 0
			}?.plus(1) ?: content.length
			"```css\n${content.substring(start, end).trimIndent()}\n```\n${KINDS[declaration.kind]}"
		}

		else -> {
			comment = commentBefore(content, declaration.full.start)
			/** A function shows its signature, wherever it is declared: its body is no help to read in a hover. */
			val code = if (declaration.full == declaration.name) describe(declaration)
			else if (declaration.kind == SymbolKind.Function) signature(declaration)
			else content.substring(declaration.full.start, declaration.full.end).lines().let { lines ->
				val shown = if (lines.size > 8) lines.take(8) + "…" else lines
				shown.joinToString("\n").replace("\n\t", "\n")
			}
			val owner =
				if (declaration.kind == SymbolKind.Prop) " of `<${declaration.file.source.componentName}>`" else ""
			val follows =
				if (declaration.reactive && declaration.kind != SymbolKind.Prop) ", which the page follows" else ""
			val type = if (declaration.kind == SymbolKind.Variable || declaration.kind == SymbolKind.Value) declaredType(declaration) else null
			val typed = if (type == null) "" else " of type `$type`"
			"```kotlin\n$code\n```\n${KINDS.getValue(declaration.kind)}$typed$owner$follows"
		}
	}
	return if (comment == null) body else "$body\n\n$comment"
}

/**
 * What the tag [name] at [word] is when Lithe reads it: the `<script kotlin>` of the component, or one of its top-level `<style>` blocks, whose end tag
 * counts too. Null for the HTML elements of the same names.
 */
private fun lithesBlock(source: LitheSource, name: String, word: Span): String? = when (name) {
	"script" -> SCRIPT_DOCUMENTATION.takeIf { SCRIPT_START.findAll(source.content).any { word.start in it.range || word.start in scriptEnd(source, it) } }
	"style" -> STYLE_DOCUMENTATION.takeIf { source.tree.styles.any { word.start >= it.span.start && word.start < it.span.end } }
	else -> null
}

private val SCRIPT_START = Regex("<script\\s+kotlin\\s*>")

/** The range of the end tag of the `<script kotlin>` that [start] opens. */
private fun scriptEnd(source: LitheSource, start: MatchResult): IntRange {
	val end = source.content.indexOf("</script", start.range.last)
	return if (end < 0) IntRange.EMPTY else end until end + "</script".length
}

private fun element(tag: String, web: WebDocumentation) =
	if (tag == "page") PAGE_DOCUMENTATION else web.element(tag)?.markdown("HTML element `<$tag>`") ?: elementDocumentation(tag)

private fun attribute(name: String, tag: String?, web: WebDocumentation): String {
	val global = name in GLOBAL_ATTRIBUTES
	val title =
		if (global || tag == null) "HTML attribute `$name`, on every element" else "Attribute `$name` of `<$tag>`"
	return web.attribute(tag.takeUnless { global }, name)?.markdown(title) ?: attributeDocumentation(name, tag, global)
}

/** The event [name] of the tag [tag], or of an element of the type [element] when no single tag is known: the type its handler gets as `it`, then MDN. */
private fun event(name: String, element: String, tag: String?, web: WebDocumentation): String {
	val target = tag?.let { "`<$it>`" } ?: "the element (`${element.substringAfterLast('.')}`)"
	val title = "The `$name` event of $target, whose handler gets `it: ${DomTypes.event(name).substringAfterLast('.')}`."
	return (web.event(name)?.markdown(title) ?: "$title\n\n${eventDocumentation(name)}") + "\n\n[Events in Lithe]($DOCS/components/events#events)"
}

private fun restDocumentation(rest: RestProp, name: String, component: Component, web: WebDocumentation) =
	"Attribute of ${rest.described}, given to the `*${rest.name}` of `<${component.name}>`\n\n" + attribute(
		name,
		rest.tags.firstOrNull(),
		web
	)

private val IT = Regex("(?<![\\w.])it(?!\\w)")

/** The listener or `@mount` block whose parameter the `it` at [offset] is. Inside a lambda of the block, `it` is the one of the lambda. */
internal fun listenerOfIt(index: FileIndex, offset: Int): Listener? {
	val all = listeners(index.file) + pageListeners(index)
	val listener = all.filter { it.params == null && offset >= it.body.start && offset <= it.body.end }
		.minByOrNull { it.body.end - it.body.start }
		?: return null
	val before = index.file.content.substring(listener.body.start, offset)
	return listener.takeIf { before.count { it == '{' } <= before.count { it == '}' } }
}

/** The `it` of a listener or of a `@mount` block that names no parameter, whose type the element and the event give. */
private fun implicitParameter(index: FileIndex, offset: Int): Hover? {
	val word = IT.findAll(index.file.content).firstOrNull { offset >= it.range.first && offset <= it.range.last + 1 }
		?: return null
	val listener = listenerOfIt(index, word.range.first) ?: return null
	val described = if (listener.event == null) "`it: ${listener.type}`\n\nThe element, once it is in the page."
	else "`it: ${listener.type}`\n\nThe `${listener.event}` event."
	return Hover(Span(word.range.first, word.range.last + 1), described)
}

/**
 * The declaration of the name at [offset], or what the HTML, the CSS and the blocks there are. [usages] tells how a declaration is used. With [kotlin], the
 * editor resolves the Kotlin of the file itself and shows the documentation of its libraries, so the guesses about them are left out and only MDN remains.
 */
fun hover(
	index: FileIndex,
	project: Project,
	offset: Int,
	web: WebDocumentation = WebDocumentation.None,
	kotlin: Boolean = false,
	usages: (Declaration) -> String? = { null },
): Hover? {
	val source = index.file.source
	val content = source.content
	val occurrence = index.symbolAt(offset, project)
	if (occurrence != null) {
		val declaration = index.declaration(occurrence.symbol, project) ?: return null
		val target = declaration.target?.let { index.declaration(it, project) } ?: declaration
		val library = if (target.kind != SymbolKind.Import) null else imported(source, target.text)?.let { path ->
			if (kotlin) path.takeIf { it.startsWith("web.") }?.let(web::library) else RuntimeDocs.markdown(target.text, listOf(path)) ?: web.library(path)
		}
		/** The editor shows a declaration of a `.kt` file from what it resolves, so only its uses are left to tell. */
		val described = if (kotlin && !target.file.source.path.endsWith(".lithe")) library else library ?: documentation(target)
		return Hover(occurrence.span, listOfNotNull(described, usages(target)).joinToString("\n\n"))
	}
	implicitParameter(index, offset)?.let { return it }
	if (rawBlocks(content).any { offset in it }) return cssHover(source, offset, web) ?: libraryHover(index, offset, web, kotlin)
	libraryHover(index, offset, web, kotlin)?.let { return it }
	val word = wordAt(content, offset) ?: return null
	val name = content.substring(word.start, word.end)
	val previous = content.getOrNull(word.start - 1)
	if (previous == '@') {
		val span = Span(word.start - 1, word.end)
		Block.entries.firstOrNull { it.word == name }?.let { return Hover(span, it.markdown) }
		Directive.entries.firstOrNull { it.word == "@$name" }?.let { return Hover(span, it.markdown) }
	}
	if (previous == '<' || previous == '/' && content.getOrNull(word.start - 2) == '<') {
		lithesBlock(source, name, word)?.let { return Hover(word, it) }
		return element(name, web)?.let { Hover(word, it) }
	}
	val open = openTag(content, word.start)?.takeUnless { it.inValue } ?: return null
	val component = componentOf(source, open.name, project)
	val rest = component?.props?.firstOrNull { it.rest }?.let(::restProp)
	val heard = name.removePrefix("on")
	if (heard != name && heard in DomTypes.events) {
		val element = rest?.element ?: if (component == null) DomTypes.element(open.name) else return null
		val tag = if (component == null) open.name else rest?.tags?.singleOrNull()
		return Hover(word, event(heard, element, tag, web))
	}
	if (component != null) return rest?.takeIf { it.takes(name) }
		?.let { Hover(word, restDocumentation(it, name, component, web)) }
	if (open.name == "page") return PageOption.entries.firstOrNull { it.word == name }?.let { Hover(word, it.description) }
	BLOCK_ATTRIBUTES["${open.name} $name"]?.let { return Hover(word, it) }
	if (open.name == "input") BOUND_INPUT_ATTRIBUTES[name]?.let { return Hover(word, it) }
	if (name !in GLOBAL_ATTRIBUTES && name !in ATTRIBUTES[open.name].orEmpty()) return null
	return Hover(word, attribute(name, open.name, web))
}

/** The qualified name an import of [source] gives the simple name [name]. */
internal fun imported(source: LitheSource, name: String): String? =
	source.tree.imports.firstOrNull { it.simpleName == name }?.path

/**
 * A name of the Kotlin of the file that nothing of the build declares, or a member of a value, which a library may declare. With [kotlin], only the MDN page
 * of a member of a browser interface: the editor documents the rest from what it resolves.
 */
private fun libraryHover(index: FileIndex, offset: Int, web: WebDocumentation, kotlin: Boolean): Hover? {
	val code =
		index.tokens.firstOrNull { offset >= it.span.start && offset <= it.span.end && it.type in LIBRARY_TOKENS }
			?: return null
	val content = index.file.content
	val name = content.substring(code.span.start, code.span.end)
	val before = content.substring(0, code.span.start).trimEnd()
	val member = before.endsWith('.') && !before.endsWith("..")
	val found = if (kotlin) {
		if (member) receiverType(index, code.span.start)?.let { web.browserMember(it, name) } else null
	} else if (!member) {
		/** A name the build declares is its own, and the runtime documents the others it exports. */
		(if (declaredByProject(index, name)) null else RuntimeDocs.markdown(name, index.file.source.tree.imports.map { it.path })) ?: web.library(name)
	} else RuntimeDocs.pageValue(before.dropLast(1).takeLastWhile { it.isLetter() } + ".$name") ?: run {
		val receiver = receiverType(index, code.span.start)
		/** Without the type of the value, a name the build declares is likely its own. */
		if (receiver == null && declaredByProject(index, name)) null else web.member(receiver, name)
	}
	return found?.let { Hover(code.span, it) }
}

private val LIBRARY_TOKENS =
	setOf(TokenType.Function, TokenType.Type, TokenType.Variable, TokenType.Method, TokenType.Property)

/** What the CSS name at [offset] of a style block is, from how it is written. */
private fun cssHover(source: LitheSource, offset: Int, web: WebDocumentation): Hover? {
	if (source.outline.children.none { it.kind == PartKind.Style && offset >= it.span.start && offset <= it.span.end }) return null
	val content = source.content
	val word = wordAt(content.replace(':', ' '), offset) ?: return null
	val name = content.substring(word.start, word.end)
	val before = content.take(word.start)
	val after = content.substring(word.end).trimStart()
	val segment = before.substring(maxOf(before.lastIndexOf('{'), before.lastIndexOf(';'), before.lastIndexOf('}')) + 1)
	val (kind, title) = when {
		before.endsWith('@') -> CssKind.AtRule to "CSS `@$name`"
		before.endsWith("::") -> CssKind.PseudoElement to "CSS `::$name`"
		after.startsWith('(') -> CssKind.Function to "CSS `$name()`"
		segment.isBlank() && after.startsWith(':') -> CssKind.Property to "CSS property `$name`"
		before.endsWith(':') && segment.trim() != ":" -> CssKind.PseudoClass to "CSS `:$name`"
		else -> return null
	}
	return web.css(kind, name)?.let { Hover(word, it.markdown(title)) }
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
