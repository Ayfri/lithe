package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.*

/** A change of the file an editor offers, which makes the diagnostic [about] go away when it has one. [preferred] is the obvious one. */
class Fix(
	val title: String,
	val replacements: List<Replacement>,
	val about: Diagnostic? = null,
	val preferred: Boolean = false
)

private val STATE_CALL = Regex("\\bby\\s+state\\s*(\\()")
private val NAMED_ARGUMENT = Regex("\\s*\\w+\\s*=(?!=)")
private val ATTRIBUTE_NAME = Regex("[^\\s=>/]+")

/**
 * The fixes of the [diagnostics] of a file, and of the names written in [within] that the file doesn't import. [mentioning] gives the files that can name
 * a prop, so that one a parent passes isn't removed.
 */
fun fixes(
	index: FileIndex,
	diagnostics: List<Diagnostic>,
	within: Span,
	mentioning: (Declaration) -> Sequence<FileIndex>
): List<Fix> =
	diagnostics.flatMap { fixes(index, it, mentioning) + listOfNotNull(silencing(index, it)) } + imports(index, within)

private fun fixes(
	index: FileIndex,
	diagnostic: Diagnostic,
	mentioning: (Declaration) -> Sequence<FileIndex>
): List<Fix> {
	val content = index.file.content
	val span = diagnostic.span
	val written = content.substring(span.start, span.end)
	/** Where the declaration starts in [written], after the comments and annotations above it. */
	val keyword = written.length - stripPrefix(written).length
	fun fix(title: String, replacements: List<Replacement>, preferred: Boolean = false) =
		listOf(Fix(title, replacements, diagnostic, preferred))

	/** The one declaration of the statement: `val a = 1; val b = 2` is a single one to the compiler, which a change of the whole would break. */
	fun declared() = scriptDeclarations(index).singleOrNull { it.name.start >= span.start && it.name.end <= span.end }

	return when (diagnostic.code) {
		DiagnosticCode.UnusedDeclaration -> {
			val name = declared() ?: return emptyList()
			fix("Remove `${name.text}`", listOf(removal(content, span)))
		}

		DiagnosticCode.UnusedProp -> {
			val prop = index.project.componentOf(index.file.key)?.propDeclarations?.firstOrNull { it.full == span }
				?: return emptyList()
			/** A parent that passes the prop would stop compiling. */
			if (references(prop, mentioning(prop), includeDeclaration = false).isNotEmpty()) return emptyList()
			fix("Remove the prop `${prop.text}`", listOf(removal(content, span)))
		}

		DiagnosticCode.UnwrittenState -> {
			val call = STATE_CALL.find(written, keyword)?.takeIf { declared() != null } ?: return emptyList()
			val open = span.start + call.groups[1]!!.range.first
			val close = KotlinScanner(content, Diagnostics(index.file.source)).closing(open)
			/** What follows the call, or a named argument, has no place in a plain value. */
			if (close != span.end - 1 || NAMED_ARGUMENT.matchAt(
					content,
					open + 1
				) != null || close == open + 1
			) return emptyList()
			val replacements = listOf(
				Replacement(Span(span.start + keyword, span.start + keyword + "var".length), "val"),
				Replacement(Span(span.start + call.range.first, open + 1), "= "),
				Replacement(Span(close, close + 1), ""),
			)
			fix("Make it a `val` without `state`", replacements, preferred = true)
		}

		DiagnosticCode.ComputedOnce -> {
			if (declared() == null) return emptyList()
			val lexemes = lex(content, Span(span.start + keyword, span.end)).filter { it.kind != LexKind.Comment && it.kind != LexKind.Newline }
			val equals = lexemes.indexOfFirst { it.isSymbol("=") }
			val value = lexemes.getOrNull(equals + 1)?.takeIf { equals >= 0 } ?: return emptyList()
			/** `val x=a` would glue `by` to the name. */
			val space = if (content[lexemes[equals].start - 1].isWhitespace()) "" else " "
			val replacements = listOf(
				Replacement(Span(lexemes[equals].start, value.start), "${space}by derived { "),
				Replacement(Span(lexemes.last().end, lexemes.last().end), " }"),
			)
			fix("Follow what it reads with `by derived { }`", replacements, preferred = true)
		}

		DiagnosticCode.UnknownEvent -> {
			val event = HANDLER_NAME.matchAt(content, span.start) ?: return emptyList()
			val meant = event.value.lowercase().replace(Regex("^(?:on)+"), "").takeIf(DomTypes::sends) ?: return emptyList()
			fix(
				"Write `on$meant`",
				listOf(Replacement(Span(span.start, span.start + event.value.length), "on$meant")),
				preferred = true
			)
		}

		DiagnosticCode.PositiveTabindex ->
			fix("Write `tabindex=\"0\"`", listOf(Replacement(span, "tabindex=\"0\"")), preferred = true)

		DiagnosticCode.UnknownAriaAttribute -> {
			val name = ATTRIBUTE_NAME.matchAt(content, span.start)?.value ?: return emptyList()
			val meant = Accessibility.meantAria(name) ?: return emptyList()
			fix("Write `$meant`", listOf(Replacement(Span(span.start, span.start + name.length), meant)), preferred = true)
		}

		DiagnosticCode.ImageWithoutAlt -> {
			if (!content.startsWith("<img", span.start)) return emptyList()
			val at = span.start + "<img".length
			fix("Add `alt=\"\"`, for a decorative image", listOf(Replacement(Span(at, at), " alt=\"\"")))
		}

		DiagnosticCode.UnusedSelector -> selectorFixes(index, diagnostic)
		else -> emptyList()
	}
}

/** Writes a `@Suppress` in front of what the warning is about: the prop, the statement, the `<style>` block or the closest element around it. */
private fun silencing(index: FileIndex, diagnostic: Diagnostic): Fix? {
	val name = diagnostic.code?.takeIf { it != DiagnosticCode.UnknownWarning }?.id ?: return null
	val content = index.file.content
	val at = diagnostic.span.start
	fun holds(span: Span) = at in span.start..<span.end
	fun closest(nodes: List<Node>): Node? {
		val node = nodes.firstOrNull { it !is TextNode && it !is CommentNode && holds(it.span) } ?: return null
		val children = ArrayList<Node>()
		node.withChildren { list -> list.also(children::addAll) }
		return closest(children) ?: node
	}

	val tree = index.file.source.tree
	val statements = Statements(content, KotlinScanner(content, Diagnostics(index.file.source)))
	val start = (tree.props.map { it.span } + tree.styles.map { it.span }).firstOrNull(::holds)?.start
		?: tree.script.firstOrNull { holds(it.span) }?.let(statements::split)?.firstOrNull { holds(it.code.span) }?.code?.span?.start
		?: closest(tree.markup)?.span?.start ?: return null
	val before = content.substring(content.lastIndexOf('\n', start - 1) + 1, start)
	val separator = if (before.isBlank()) "\n$before" else " "
	return Fix("Silence `$name` here with `@Suppress`", listOf(Replacement(Span(start, start), "@Suppress(\"$name\")$separator")), diagnostic)
}

/** [span] with its line when nothing else is on it, and with the documentation comment above it. */
private fun removal(content: String, span: Span): Replacement {
	val lineStart = content.lastIndexOf('\n', span.start - 1) + 1
	val lineEnd = content.indexOf('\n', span.end).let { if (it < 0) content.length else it + 1 }
	val rest = content.substring(span.end, lineEnd).trim()
	if (content.substring(lineStart, span.start)
			.isNotBlank() || rest.isNotEmpty() && rest != ";" && !rest.startsWith("//")
	) return Replacement(span, "")
	var start = lineStart
	val above = content.take(lineStart).trimEnd()
	if (above.endsWith("*/")) {
		val comment = above.lastIndexOf("/**")
		if (comment >= 0 && "*/" !in above.substring(comment, above.length - 2)) start =
			content.lastIndexOf('\n', comment) + 1
	}
	return Replacement(Span(start, lineEnd), "")
}

private fun selectorFixes(index: FileIndex, diagnostic: Diagnostic): List<Fix> {
	val content = index.file.content
	val span = diagnostic.span
	val diagnostics = Diagnostics(index.file.source)
	val scanner = KotlinScanner(content, diagnostics)

	fun find(items: List<CssItem>): CssItem.Rule? =
		items.filterIsInstance<CssItem.Rule>().firstNotNullOfOrNull { rule ->
			if (span.start >= rule.span.start && span.end <= rule.brace) rule else find(rule.items)
		}

	val rule = index.file.source.tree.styles.firstNotNullOfOrNull {
		find(
			CssParser(
				content,
				scanner,
				diagnostics,
				it.content
			).parse()
		)
	}
		?: return emptyList()
	val selectors = selectorSpans(content, scanner, rule)
	val at = selectors.indexOf(span)
	if (at < 0) return emptyList()
	val written = content.substring(span.start, span.end)
	val removal = when {
		selectors.size == 1 -> Fix("Remove the rule", listOf(removal(content, rule.span)), diagnostic)
		else -> {
			/** With the comma that separates it from the next one, or from the one before. */
			val gone = if (at == 0) Span(span.start, selectors[1].start) else Span(selectors[at - 1].end, span.end)
			Fix("Remove the selector", listOf(Replacement(gone, "")), diagnostic)
		}
	}
	val global = Fix(
		"Match elements from elsewhere with `:global(...)`",
		listOf(Replacement(span, ":global($written)")),
		diagnostic
	)
	return listOf(removal, global)
}

/** The imports of the components and `.kt` declarations that a name in [within] may stand for, when the file doesn't know it. */
private fun imports(index: FileIndex, within: Span): List<Fix> {
	val content = index.file.content
	val project = index.project
	val outline = outline(index.file.source)
	fun touches(span: Span) = span.start <= within.end && span.end >= within.start

	val tags = outline.walk().filter { it.kind == PartKind.Component && touches(it.selection) }
		.filter { componentOf(index.file.source, it.name, project) == null }
		.flatMap { tag -> project.components.filter { it.name == tag.name }.map { it.qualifiedName } }

	val known = index.occurrences.mapTo(HashSet()) { it.span.start }
	val code =
		outline.walk().firstOrNull { (it.kind == PartKind.Script || it.kind == PartKind.Code) && touches(it.span) }
	val names = if (code == null) emptySequence() else {
		val lexemes = lex(content, code.span)
		lexemes.indices.asSequence().filter { at ->
			val lexeme = lexemes[at]
			/** A member comes after a `.`, and needs the type of what is before it. */
			lexeme.kind == LexKind.Identifier && touches(lexeme.span) && lexeme.start !in known &&
				lexemes.getOrNull(at - 1)?.text !in setOf(".", "?.", "::", "import", "package")
		}.flatMap { at ->
			project.kotlinByName.entries.filter { (name, declaration) -> declaration.text == lexemes[at].text && '.' in name }
				.map { it.key }
		}
	}
	val imported = index.file.source.tree.imports.mapTo(HashSet()) { it.path }
	return (tags + names).distinct().filter { it !in imported }.map { name ->
		val (text, at) = importEdit(content, "import $name")
		Fix("Import `$name`", listOf(Replacement(Span(at, at), text)))
	}.toList()
}
