package io.github.ayfri.lithe.compiler

import io.github.ayfri.lithe.compiler.editor.PartKind
import io.github.ayfri.lithe.compiler.editor.outline

/**
 * Warns about what a component declares and never needs: a prop or a script declaration whose name appears nowhere else in the file, and a `state` nothing
 * writes. Both look at the whole text, comments and strings included, so they stay silent whenever the name could be used.
 */
internal fun lint(source: LitheSource, file: LitheFile, script: List<Statement>, diagnostics: Diagnostics) {
	if (file.props.isEmpty() && script.isEmpty()) return
	val words = Words(source.content)
	fun unused(name: String) = words.counts[name] == 1

	for (prop in file.props) {
		if (unused(prop.name)) diagnostics.warning(prop.span, "the prop `${prop.name}` is never used", DiagnosticCode.UnusedProp)
	}
	for (statement in script) {
		/** One name only: a destructuring can need some of its names, and an `operator fun` is called without its name. */
		val name = statement.declares.singleOrNull() ?: continue
		if (!OWN_NAME.containsMatchIn(statement.declaration)) continue
		if (unused(name)) diagnostics.warning(statement.code.span, "`$name` is never used", DiagnosticCode.UnusedDeclaration)
		else if (name !in words.written && STATE.containsMatchIn(statement.declaration)) {
			val message = "`$name` is never assigned or bound, so it never changes and a `val` without `state` is enough"
			diagnostics.warning(statement.code.span, message, DiagnosticCode.UnwrittenState)
		}
	}
}

/**
 * Warns about the calls of `uniqueId()` that give another id each time they run again: in an expression of the markup, which the page reads more than once,
 * and in a `derived` block. A lambda runs when it is called, which is meant.
 */
internal fun lintUniqueIds(text: String, scanner: KotlinScanner, file: LitheFile, script: List<Statement>, diagnostics: Diagnostics) {
	/** The file means its own function. */
	if (file.imports.any { it.simpleName == UNIQUE_ID && it.path != UNIQUE_ID_PATH } || script.any { UNIQUE_ID in it.declares }) return
	fun warn(code: Span, message: String) {
		for (reference in scanner.references(code)) {
			if (text.at(reference) == UNIQUE_ID && text.substring(reference.end, code.end).trimStart().startsWith('(')) {
				diagnostics.warning(reference, message, DiagnosticCode.NewUniqueId)
			}
		}
	}
	walkMarkup(file.markup) { code, once ->
		if (!once && !code.code.trimStart().startsWith('{')) {
			warn(code.span, "`uniqueId()` gives a new id each time the markup reads it, call it in the script or in an `@val`")
		}
	}
	for (statement in script) {
		if (!DERIVED.containsMatchIn(statement.declaration)) continue
		warn(statement.code.span, "`uniqueId()` gives a new id each time this `derived` is computed, call it in the script or in an `@val`")
	}
}

private const val UNIQUE_ID = "uniqueId"
private const val UNIQUE_ID_PATH = "io.github.ayfri.lithe.uniqueId"
private val DERIVED = Regex("^[^{=]*\\b(?:val|var)\\s+[^={]*?\\sby\\s+derived\\b")

/**
 * Warns about the selectors of a `<style>` block that never apply: one of their parts matches no element the component writes, with the test that gives
 * elements the scope class. A part stays quiet when the Kotlin of the file may add its names while the page runs: it names one of them, or changes class
 * lists.
 */
internal fun lintStyles(source: LitheSource, markup: List<Node>, stylesheet: Stylesheet, diagnostics: Diagnostics) {
	val elements = ArrayList<ElementNode>()
	fun collect(nodes: List<Node>) {
		for (node in nodes) {
			/** No style applies in `<head>`, whose elements get no scope class. */
			if (node is HeadNode) continue
			if (node is ElementNode) elements += node
			node.withChildren { it.also(::collect) }
		}
	}
	collect(markup)

	/** A runtime value of the style block is a custom property set on an element of the component, so one without any would never set it. */
	val unset = stylesheet.variables.firstOrNull()?.takeIf { elements.isEmpty() }
	if (unset != null) diagnostics.error(
		unset.parts.filterIsInstance<VariablePart.Value>().first().value.items.first().span,
		"a runtime value of the style block is set on the elements of its component, and this one writes no element for it to sit on",
	)

	/** Only read for a part that matches nothing, since it takes a second parse. */
	val kotlin by lazy {
		outline(source).walk().filter { it.kind == PartKind.Script || it.kind == PartKind.Code }
			.joinToString("\n") { source.content.substring(it.span.start, it.span.end) }
	}
	fun added(target: SelectorTarget) = target.classes.isNotEmpty() && CLASS_CHANGE.containsMatchIn(kotlin) ||
		(target.classes + target.ids).any { Regex("(?<![\\w\\x{80}-\\x{10FFFF}-])${Regex.escape(it)}(?![\\w\\x{80}-\\x{10FFFF}-])").containsMatchIn(kotlin) }

	for (selector in stylesheet.selectors) {
		if (selector.targets.all { target -> elements.any(target::matches) || added(target) }) continue
		val written = source.content.substring(selector.span.start, selector.span.end).replace(WHITESPACE, " ")
		val message = "the selector `$written` matches no element of this component, `:global(...)` or a `<style global>` block reaches the elements it " +
			"doesn't write"
		diagnostics.warning(selector.span, message, DiagnosticCode.UnusedSelector)
	}
}

/** Code that gives elements classes while the page runs. */
internal val CLASS_CHANGE = Regex("\\bclass(?:List|Name)\\b")
private val WHITESPACE = Regex("\\s+")

private val OWN_NAME = Regex("^(?:val|var|fun)\\b")
private val STATE = Regex("^var\\s+\\w+\\s*(?::[^=]*?)?\\s+by\\s+state\\b")

/**
 * How often each word of [text] appears, and which ones are written: assigned, `+=` and `++` included, referenced as `::name`, which binds it, or filled
 * by a `@ref`. One walk by hand for every name at once: regexes take a third of the compilation, and one search per name seconds on a large component.
 */
private class Words(private val text: String) {
	val counts = HashMap<String, Int>()
	val written = HashSet<String>()

	init {
		var start = 0
		while (start < text.length) {
			if (!KotlinScanner.isIdentifierPart(text[start])) {
				start++
				continue
			}
			var end = start + 1
			while (end < text.length && KotlinScanner.isIdentifierPart(text[end])) end++
			val word = text.substring(start, end)
			counts.merge(word, 1, Int::plus)
			if (isWritten(start, end)) written += word
			start = end
		}
	}

	private fun isWritten(start: Int, end: Int): Boolean {
		var before = start - 1
		while (before >= 0 && text[before].isWhitespace()) before--
		fun follows(token: String) = text.regionMatches(before + 1 - token.length, token, 0, token.length)
		if (follows("++") || follows("--") || follows("::") || follows("@ref={")) return true
		/** A member of another value. */
		if (text.getOrNull(start - 1) == '.') return false
		var after = end
		while (after < text.length && text[after].isWhitespace()) after++
		val next = text.getOrNull(after + 1)
		return when (text.getOrNull(after)) {
			'=' -> next != '='
			'+' -> next == '=' || next == '+'
			'-' -> next == '=' || next == '-'
			'*', '/', '%' -> next == '='
			else -> false
		}
	}
}
