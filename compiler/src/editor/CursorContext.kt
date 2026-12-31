package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.Span
import io.github.ayfri.lithe.compiler.VOID_ELEMENTS

/**
 * What a file expects at an offset. It reads the text rather than the tree, because a file being typed seldom parses. [replace] is the part already
 * written, which a completion replaces.
 */
internal sealed interface CursorContext {
	val replace: Span

	/** After `<`, or `</` when [closing] is the name of the element still open there. */
	data class TagName(override val replace: Span, val closing: String?) : CursorContext

	/** Where an attribute goes, in the start tag of [tag], which has the attributes [present] already. */
	data class AttributeName(override val replace: Span, val tag: String, val present: Set<String>) : CursorContext

	/** In the quoted value of the [attribute] of a [tag], outside any `{}`. */
	data class AttributeValue(override val replace: Span, val tag: String, val attribute: String) : CursorContext

	/** After a `@` of the markup. */
	data class BlockName(override val replace: Span) : CursorContext

	/** A name in Kotlin code, [open] when the `{` of the expression isn't closed yet, and [member] after a `.`, where it is read on a value. */
	data class Expression(override val replace: Span, val open: Boolean, val member: Boolean = false) : CursorContext

	/** The path of an `import` of the script. */
	data class ImportPath(override val replace: Span) : CursorContext

	/** After the `.` of a selector of a style block. */
	data class ClassName(override val replace: Span) : CursorContext

	/** A property, an at-rule or a pseudo-class of a style block. */
	data class Css(override val replace: Span, val kind: CssKind) : CursorContext
}

/** The start tag an offset is in: its [name] and the text between the name and the offset, [inValue] inside a quoted or braced value. */
internal class OpenTag(val name: String, val start: Int, val attributes: String, val inValue: Boolean)

private val SCRIPT_OR_STYLE = Regex("<(script|style)\\b([^>]*)>([\\s\\S]*?)(?:</\\1\\s*>|$)")
private val TAG_NAME = Regex("</?([A-Za-z][\\w-]*)?$")
private val BLOCK = Regex("(?<![\\w])@(\\w*)$")
private val ATTRIBUTE_PREFIX = Regex("(?<=\\s)(@?[A-Za-z_][\\w:-]*|@)?$")
private val ATTRIBUTE_NAME = Regex("(?<=\\s)@?[A-Za-z_][\\w:-]*")
private val ATTRIBUTE_VALUE = Regex("([A-Za-z_][\\w:-]*)\\s*=\\s*([\"'])([^\"'{}]*)$")
private val IMPORT = Regex("(?m)^[ \\t]*import[ \\t]+([\\w.]*)$")
private val CLASS_PREFIX = Regex("\\.([A-Za-z_\\x{80}-\\x{10FFFF}-][\\w\\x{80}-\\x{10FFFF}-]*)?$")
private val WORD_PREFIX = Regex("[A-Za-z_]\\w*$")
/** A tag with its attributes, whose `/>` is left out of them. Possessive, or a long value overflows the stack. */
private val TAG = Regex("<(/?)([A-Za-z][\\w-]*)((?:\"[^\"]*+\"|'[^']*+'|\\{(?:[^{}]++|\\{[^{}]*+\\})*+\\}|[^<>\"'{}/]++|/(?!>))*+)(/?)>")

/** The offsets in the content of the `<script>` and `<style>` blocks, the one right after each content included. */
internal fun rawBlocks(content: String): List<IntRange> = SCRIPT_OR_STYLE.findAll(content).map { contentRange(it) }.toList()

private fun contentRange(match: MatchResult) = match.groups[3]!!.range.let { it.first..it.last + 1 }

private fun rawBlock(content: String, offset: Int) = SCRIPT_OR_STYLE.findAll(content).firstOrNull { offset in contentRange(it) }

/** The start tag [offset] is in, whatever follows it. */
internal fun openTag(content: String, offset: Int): OpenTag? {
	var start = content.lastIndexOf('<', offset - 1)
	while (start >= 0) {
		if (content.getOrNull(start + 1)?.isLetter() == true) {
			var end = start + 1
			while (end < content.length && (content[end].isLetterOrDigit() || content[end] == '-' || content[end] == '_')) end++
			if (offset > end) scan(content, end, offset)?.let { inValue ->
				return OpenTag(content.substring(start + 1, end), start, content.substring(end, offset), inValue)
			}
		}
		start = content.lastIndexOf('<', start - 1)
	}
	return null
}

/** Null when the tag closes between [from] and [to], otherwise whether [to] is inside a value. */
private fun scan(content: String, from: Int, to: Int): Boolean? {
	var depth = 0
	var quote: Char? = null
	for (index in from until to) {
		val char = content[index]
		when {
			quote != null -> if (char == quote && content[index - 1] != '\\') quote = null
			char == '"' || char == '\'' -> quote = char
			char == '{' -> depth++
			char == '}' -> if (--depth < 0) return null
			depth == 0 && (char == '>' || char == '<') -> return null
		}
	}
	return depth > 0 || quote != null
}

/** The element or component opened before [offset] and not closed yet. */
private fun unclosed(content: String, offset: Int): String? {
	val open = ArrayList<String>()
	for (match in TAG.findAll(SCRIPT_OR_STYLE.replace(content.substring(0, offset)) { " ".repeat(it.value.length) })) {
		val (slash, name, _, selfClosing) = match.destructured
		if (slash.isNotEmpty()) {
			val index = open.lastIndexOf(name)
			if (index >= 0) while (open.size > index) open.removeLast()
		} else if (selfClosing.isEmpty() && name !in VOID_ELEMENTS) open += name
	}
	return open.lastOrNull()
}

private val CSS_PROPERTY = Regex("^\\s*([A-Za-z-]*)$")
private val CSS_AT_RULE = Regex("(?:^|\\s)@([A-Za-z-]*)$")
private val CSS_PSEUDO = Regex("[^\\s:]?(::?)([A-Za-z-]*)$")
/** In the Kotlin of a `${...}` still open, or at the name of a `$name`. */
private val CSS_CODE = Regex("\\$(?:\\{[^}]*|(?:[A-Za-z_]\\w*)?)$")

/** What the CSS that starts at [from] expects at [offset]: a property inside a rule, a selector, Kotlin, or a value, which nothing completes. */
private fun style(content: String, from: Int, offset: Int): CursorContext? {
	val css = content.substring(from, offset)
	if (CSS_CODE.containsMatchIn(css)) return expression(content, offset, open = false)
	/** What is written since the last rule or declaration ended. */
	val segment = css.substring(maxOf(css.lastIndexOf('{'), css.lastIndexOf(';'), css.lastIndexOf('}')) + 1)
	fun replacing(written: String) = Span(offset - written.length, offset)
	CSS_AT_RULE.find(segment)?.let { return CursorContext.Css(replacing(it.groupValues[1]), CssKind.AtRule) }
	val inside = css.count { it == '{' } > css.count { it == '}' }
	CSS_PROPERTY.find(segment)?.takeIf { inside }?.let { return CursorContext.Css(replacing(it.groupValues[1]), CssKind.Property) }
	/** A `property: value` has a space or the start of the line after its colon, a pseudo-class is glued to its selector. */
	val declaration = inside && Regex("^\\s*[A-Za-z-]+\\s*:").containsMatchIn(segment) && !segment.trimStart().startsWith('&')
	if (declaration) return null
	CSS_PSEUDO.find(segment)?.let {
		return CursorContext.Css(replacing(it.groupValues[2]), if (it.groupValues[1] == "::") CssKind.PseudoElement else CssKind.PseudoClass)
	}
	return CLASS_PREFIX.find(segment)?.let { CursorContext.ClassName(replacing(it.groupValues[1])) }
}

/** A name of Kotlin code that ends at [offset], a member after a `.` but not after the `..` of a range. */
private fun expression(content: String, offset: Int, open: Boolean): CursorContext.Expression {
	val word = WORD_PREFIX.find(content.substring(0, offset))?.value.orEmpty()
	val start = offset - word.length
	val member = content.getOrNull(start - 1) == '.' && content.getOrNull(start - 2) != '.'
	return CursorContext.Expression(Span(start, offset), open, member)
}

/** Whether the `{` before [offset] starts an expression that isn't closed: markup braces end their line or start with a tag. */
private fun openExpression(content: String, offset: Int): Boolean {
	var depth = 0
	var index = offset - 1
	while (index >= 0 && content[index] != '\n') {
		when (content[index]) {
			'}' -> depth++
			'{' -> if (depth-- == 0) return content.getOrNull(index + 1)?.let { !it.isWhitespace() && it != '<' } ?: true
			'>', '<' -> if (depth == 0 && content.getOrNull(index - 1) != '-') return false
		}
		index--
	}
	return false
}

internal fun cursorContext(source: LitheSource, offset: Int): CursorContext? {
	val content = source.content
	val before = content.substring(0, offset)
	val raw = rawBlock(content, offset)
	if (raw != null) {
		val (tag, attributes) = raw.destructured
		return when {
			tag == "style" -> style(content, raw.groups[3]!!.range.first, offset)
			attributes.trim() != "kotlin" -> null
			else -> IMPORT.find(before)?.let { CursorContext.ImportPath(Span(offset - it.groupValues[1].length, offset)) }
				?: expression(content, offset, open = false)
		}
	}

	TAG_NAME.find(before)?.takeIf { openTag(content, it.range.first)?.inValue != true }?.let { match ->
		val name = match.groups[1]?.value.orEmpty()
		val closing = if (match.value.startsWith("</")) unclosed(content, match.range.first) else null
		return CursorContext.TagName(Span(offset - name.length, offset), closing)
	}
	openTag(content, offset)?.let { tag ->
		if (tag.inValue) {
			ATTRIBUTE_VALUE.find(tag.attributes)?.let { match ->
				val written = match.groupValues[3].substringAfterLast(' ')
				return CursorContext.AttributeValue(Span(offset - written.length, offset), tag.name, match.groupValues[1])
			}
			return expression(content, offset, open = !closes(content, offset))
		}
		val prefix = ATTRIBUTE_PREFIX.find(tag.attributes) ?: return null
		val present = ATTRIBUTE_NAME.findAll(tag.attributes.substring(0, prefix.range.first)).mapTo(HashSet()) { it.value }
		return CursorContext.AttributeName(Span(offset - prefix.value.length, offset), tag.name, present)
	}
	BLOCK.find(before)?.let { return CursorContext.BlockName(Span(offset - it.groupValues[1].length, offset)) }
	val code = outline(source).walk().any { it.kind == PartKind.Code && offset >= it.span.start && offset <= it.span.end }
	if (code) return expression(content, offset, open = false)
	return if (openExpression(content, offset)) expression(content, offset, open = true) else null
}

/** Whether a `}` follows on the line before any other `{`. */
private fun closes(content: String, offset: Int): Boolean {
	for (index in offset until content.length) {
		when (content[index]) {
			'}' -> return true
			'{', '\n' -> return false
		}
	}
	return false
}
