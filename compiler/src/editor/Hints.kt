package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.AwaitNode
import io.github.ayfri.lithe.compiler.BrowserValues
import io.github.ayfri.lithe.compiler.Diagnostics
import io.github.ayfri.lithe.compiler.IfNode
import io.github.ayfri.lithe.compiler.Kotlin
import io.github.ayfri.lithe.compiler.KotlinScanner
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.Node
import io.github.ayfri.lithe.compiler.Span
import io.github.ayfri.lithe.compiler.VAL_BINDING
import io.github.ayfri.lithe.compiler.WhenNode
import io.github.ayfri.lithe.compiler.withChildren

enum class HintKind { Type, Parameter, Label }

/** Text an editor shows at [offset] without it being in the file, [tooltip] in Markdown. */
class Hint(val offset: Int, val label: String, val kind: HintKind, val tooltip: String? = null)

/** A literal argument, which says nothing about what it is for. */
private val LITERAL = Regex("-?\\d[\\w.]*|\"[\\s\\S]*\"|'[\\s\\S]*'|true|false|null")
/** Possessive, or a long initial value overflows the stack. */
private val STATE_LITERAL = Regex("\\bvar\\s+([A-Za-z_]\\w*)\\s+by\\s+state\\s*\\(\\s*((?:\"[^\"\\n]*+\"|'[^'\\n]*+'|[^()\"'\\n]++)*+|listOf\\([^()\\n]*\\))\\s*\\)")
private val INT = Regex("-?\\d[\\d_]*")
private val LONG = Regex("-?\\d[\\d_]*L")
private val DOUBLE = Regex("-?\\d[\\d_]*\\.\\d[\\d_]*")
private val FLOAT = Regex("-?\\d[\\d_]*(?:\\.\\d[\\d_]*)?[fF]")
private val IT = Regex("(?<![\\w.])it(?!\\w)")
private val PAGE_VALUE = Regex("\\b(?:val|var)\\s+([A-Za-z_]\\w*)\\s+by\\s+((?:window|document)(?:\\s*\\.\\s*\\w+)+)\\s*\\(\\s*\\)")
private val KEPT_VALUE = Regex("\\b(?:val|var)\\s+([A-Za-z_]\\w*)\\s+by\\s+(?:window|document|localStorage|sessionStorage)\\s*\\.")
private val FOLLOWING = setOf("derived", "effect")
/** The blocks whose reads the surrounding one doesn't follow: they run later, or ask not to be followed. */
private val UNFOLLOWED = Regex(
	"(?<!\\w)(?:untracked|onDispose|on[a-z]+|queueMicrotask|requestAnimationFrame|requestIdleCallback|setTimeout|setInterval|launch|then)" +
		"\\s*(?:\\(\\s*(?:[^(){}]*\\)\\s*)?)?\\{",
)
private val BLOCK_OPEN = Regex("\\s*\\{")
/** What follows a name that is only written. */
private val ASSIGNMENT = Regex("\\s*=(?!=)")

/** From how many lines an element or a block says at its end what it closes. */
private const val LONG_PART = 15

/** The type of a literal, which Kotlin infers from how it is written, or null for anything else. */
internal fun literalType(code: String): String? = when {
	code.startsWith('"') && code.endsWith('"') && code.count { it == '"' } == 2 -> "String"
	code.length > 2 && code.startsWith('\'') && code.endsWith('\'') -> "Char"
	code == "true" || code == "false" -> "Boolean"
	INT.matches(code) -> if (code.replace("_", "").toIntOrNull() != null) "Int" else "Long"
	LONG.matches(code) -> "Long"
	FLOAT.matches(code) -> "Float"
	DOUBLE.matches(code) -> "Double"
	code.startsWith("listOf(") && code.endsWith(")") -> {
		val types = code.removePrefix("listOf(").removeSuffix(")").split(',').map { literalType(it.trim()) }
		types.distinct().singleOrNull()?.let { "List<$it>" }
	}
	else -> null
}

private val STATE_TYPE = Regex("\\bby\\s+state\\s*<(.+)>\\s*\\(")
private val INITIAL = Regex("^(?:val|var)\\s+\\w+\\s*=\\s*(.+?)\\s*$")

/**
 * The type of a `val` or `var` of the script that Lithe reads from how it is written, which the hover of its name tells like the hint after it: a literal,
 * `state` of a literal or with its type argument, or a value of the page. Null when the declaration writes its type already, and for what only the Kotlin
 * compiler infers.
 */
internal fun declaredType(declaration: Declaration): String? {
	val content = declaration.file.content
	val text = content.substring(declaration.full.start, declaration.full.end)
	val name = Regex.escape(declaration.text)
	if (Regex("^(?:val|var)\\s+$name\\s*:").containsMatchIn(text)) return null
	STATE_LITERAL.find(text)?.takeIf { it.groupValues[1] == declaration.text }?.let { literalType(it.groupValues[2].trim()) }?.let { return it }
	STATE_TYPE.find(text.lineSequence().first())?.groupValues?.get(1)?.trim()?.let { return it }
	PAGE_VALUE.find(text)?.takeIf { it.groupValues[1] == declaration.text }
		?.let { BrowserValues.STAND_INS[it.groupValues[2].filterNot(Char::isWhitespace)] }?.let(::literalType)?.let { return it }
	BrowserValues.keptDefault(text)?.let(::literalType)?.let { return it }
	return INITIAL.find(text.lineSequence().first())?.let { literalType(it.groupValues[1]) }
}

/** `web.pointer.PointerEvent` as it is written once imported. */
private fun simple(type: String) = type.replace(Regex("\\b(?:[a-z]\\w*\\.)+(?=[A-Z])"), "")

/** What a `derived` or an `effect` reads is what runs it again. A short block shows it, a long one says it at its start. */
private fun followed(index: FileIndex, project: Project): List<Hint> {
	val content = index.file.content
	val scanner = KotlinScanner(content, Diagnostics(index.file.source))
	fun block(open: Int) = scanner.closing(open).takeIf { it >= 0 }?.let { Span(open, it) }

	return index.tokens.mapNotNull { token ->
		if (content.substring(token.span.start, token.span.end) !in FOLLOWING) return@mapNotNull null
		val open = BLOCK_OPEN.matchAt(content, token.span.end)?.range?.last ?: return@mapNotNull null
		val body = block(open)?.takeIf { content.substring(it.start, it.end).count { char -> char == '\n' } >= 2 } ?: return@mapNotNull null
		val skipped = UNFOLLOWED.findAll(content.substring(0, body.end), body.start + 1).mapNotNull { block(it.range.last) }.toList()
		val names = index.occurrences.filter { use ->
			use.span.start > body.start && use.span.end < body.end && skipped.none { use.span.start > it.start && use.span.end < it.end } &&
				index.declaration(use.symbol, project)?.reactive == true && ASSIGNMENT.matchAt(content, use.span.end) == null
		}.map { content.substring(it.span.start, it.span.end) }.distinct()
		if (names.isEmpty()) return@mapNotNull null
		val tooltip = "A change of ${names.joinToString { "`$it`" }} runs this block again, as does one of what the functions it calls read."
		Hint(body.start + 1, "follows ${names.joinToString()}", HintKind.Label, tooltip)
	}
}

/**
 * The `val name = value` of `@if`, `@else if`, `@when` and `@await`: a hint with the type of a value Lithe reads from how it is written. The VS Code
 * extension asks the Kotlin language server for the others. A type written after the name needs no hint.
 */
private fun blockValues(index: FileIndex): List<Hint> {
	val found = ArrayList<Hint>()

	fun read(code: Kotlin?) {
		val binding = code?.let { VAL_BINDING.find(it.code) }?.takeIf { it.groups[2] == null } ?: return
		val type = literalType(code.code.substring(binding.range.last + 1).trim()) ?: return
		found += Hint(code.span.start + binding.groups[1]!!.range.last + 1, ": $type", HintKind.Type)
	}

	fun walk(nodes: List<Node>) {
		for (node in nodes) {
			when (node) {
				is IfNode -> node.branches.forEach { read(it.condition) }
				is WhenNode -> read(node.subject)
				is AwaitNode -> read(node.header)
				else -> Unit
			}
			node.withChildren { it.also(::walk) }
		}
	}

	walk(index.file.source.tree.markup)
	return found
}

/** The hints of the part of the file [within] covers. */
fun hints(index: FileIndex, project: Project, within: Span): List<Hint> {
	val content = index.file.content
	val found = ArrayList<Hint>()

	for (call in index.calls) {
		/** With one parameter, the name of the function says what it takes: `state(0)`. */
		val params = call.callee?.let { index.declaration(it, project) }?.params?.takeIf { it.size > 1 } ?: continue
		/** After a named argument, the position of the next ones doesn't tell their parameter. */
		for ((argument, param) in call.arguments.takeWhile { !it.named }.zip(params)) {
			val written = content.substring(argument.span.start, argument.span.end)
			if (LITERAL.matches(written)) found += Hint(argument.span.start, "${param.text}:", HintKind.Parameter)
		}
	}

	for (listener in listeners(index.file) + pageListeners(index)) {
		val type = simple(listener.type)
		val tooltip = "`${listener.type}`"
		val params = listener.params
		if (params != null) {
			if (':' !in content.substring(params.start, params.end)) found += Hint(params.end, ": $type", HintKind.Type, tooltip)
		} else if (IT.containsMatchIn(content.substring(listener.body.start, listener.body.end))) {
			found += Hint(listener.body.start, "it: $type ->", HintKind.Parameter, tooltip)
		}
	}

	for (code in index.file.source.tree.script) {
		val script = content.substring(code.span.start, code.span.end)
		for (match in STATE_LITERAL.findAll(script)) {
			val type = literalType(match.groupValues[2].trim()) ?: continue
			found += Hint(code.span.start + match.groups[1]!!.range.last + 1, ": $type", HintKind.Type)
		}
		for (match in PAGE_VALUE.findAll(script)) {
			val path = match.groupValues[2].filterNot(Char::isWhitespace)
			val type = BrowserValues.STAND_INS[path]?.let(::literalType) ?: continue
			found += Hint(code.span.start + match.groups[1]!!.range.last + 1, ": $type", HintKind.Type, "The value of `$path` in the page.")
		}
		for (match in KEPT_VALUE.findAll(script)) {
			val type = BrowserValues.keptDefault(script.substring(match.range.first).lineSequence().first())?.let(::literalType) ?: continue
			found += Hint(code.span.start + match.groups[1]!!.range.last + 1, ": $type", HintKind.Type)
		}
	}

	found += blockValues(index)
	found += followed(index, project)

	for (part in outline(index.file.source).walk()) {
		val label = when (part.kind) {
			/** The end tag names the element already, its id or classes tell which one it is. */
			PartKind.Element -> part.name.dropWhile { it != '#' && it != '.' }
			PartKind.Block, PartKind.Fill, PartKind.LocalMarkup -> if (part.name.startsWith('@')) part.name else "@fun ${part.name.substringBefore('(')}"
			else -> continue
		}
		if (label.isEmpty() || content.substring(part.span.start, part.span.end).count { it == '\n' } < LONG_PART) continue
		val lineEnd = content.indexOf('\n', part.span.end - 1).let { if (it < 0) content.length else it }
		if (content.substring(part.span.end, maxOf(part.span.end, lineEnd)).isBlank()) found += Hint(part.span.end, label, HintKind.Label)
	}

	/** A block and its first branch end together, and close with the same label. */
	return found.filter { it.offset >= within.start && it.offset <= within.end }.distinctBy { it.offset to it.label }.sortedBy { it.offset }
}

/** A call being written: the [label] of what it calls, its [parameters] and the one [active] at the cursor. */
class Signature(val label: String, val parameters: List<String>, val active: Int, val documentation: String)

/** The call whose parentheses [offset] is in. */
fun signature(index: FileIndex, project: Project, offset: Int): Signature? {
	/** A call still open ends the parse there, so it is read with its brackets closed. */
	val closers = openBrackets(index.file.content, offset)
	val readable = if (closers.isEmpty()) index else {
		val source = index.file.source
		val closed = source.content.substring(0, offset) + closers + source.content.substring(offset)
		index(EditorFile(index.file.key, LitheSource(source.path, closed)), project)
	}
	val call = readable.calls.filter { offset >= it.parens.start && offset <= it.parens.end }.minByOrNull { it.parens.end - it.parens.start } ?: return null
	val callee = call.callee?.let { readable.declaration(it, project) } ?: return null
	val params = callee.params ?: return null
	val content = callee.file.content
	val parameters = params.map { content.substring(it.name.start, parameterEnd(content, it.name.end)).trim() }
	val argument = call.arguments.indexOfFirst { offset <= it.span.end }.let { if (it < 0) call.arguments.size else it }
	val named = call.arguments.getOrNull(argument)?.takeIf { it.named }?.let { named ->
		val written = readable.file.content.substring(named.span.start, named.span.end).substringBefore('=').trim()
		params.indexOfFirst { it.text == written }
	}
	return Signature("${callee.text}(${parameters.joinToString()})", parameters, named ?: argument, documentation(callee))
}

/** The end of the parameter that goes on at [from]: the `,` or `)` that closes it. */
private fun parameterEnd(content: String, from: Int): Int {
	var depth = 0
	for (index in from until content.length) {
		when (content[index]) {
			'(', '<', '[', '{' -> depth++
			'>' -> if (content[index - 1] != '-') depth--
			')', ']', '}' -> if (depth-- == 0) return index
			',' -> if (depth == 0) return index
		}
	}
	return content.length
}

/** The brackets left open on the line before [offset], as the text that closes them, when one of them is a parenthesis. */
private fun openBrackets(content: String, offset: Int): String {
	val open = ArrayDeque<Char>()
	for (index in content.lastIndexOf('\n', offset - 1) + 1 until offset) {
		when (content[index]) {
			'(' -> open.addLast(')')
			'{' -> open.addLast('}')
			'[' -> open.addLast(']')
			')', '}', ']' -> if (open.lastOrNull() == content[index]) open.removeLast()
		}
	}
	/** Markup braces that end their line open a block, which the end of the file closes for the parser. */
	if (')' !in open || content.getOrNull(offset) == ')') return ""
	return open.asReversed().joinToString("")
}
