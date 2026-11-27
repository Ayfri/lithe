package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.Span
import io.github.ayfri.lithe.compiler.VOID_ELEMENTS

/**
 * What the markup expects at an offset. It reads the text rather than the tree, because a file being typed seldom parses. [replace] is the part already
 * written, which a completion replaces.
 */
internal sealed interface CursorContext {
	val replace: Span

	/** After `<`, or `</` when [closing] is the name of the element still open there. */
	data class TagName(override val replace: Span, val closing: String?) : CursorContext

	/** Where an attribute goes, in the start tag of [tag], which has the attributes [present] already. */
	data class AttributeName(override val replace: Span, val tag: String, val present: Set<String>) : CursorContext

	/** After a `@` of the markup. */
	data class BlockName(override val replace: Span) : CursorContext
}

/** The start tag an offset is in: its [name] and the text between the name and the offset, [inValue] inside a quoted or braced value. */
internal class OpenTag(val name: String, val start: Int, val attributes: String, val inValue: Boolean)

private val SCRIPT_OR_STYLE = Regex("<(script|style)\\b[^>]*>([\\s\\S]*?)(?:</\\1\\s*>|$)")
private val TAG_NAME = Regex("</?([A-Za-z][\\w-]*)?$")
private val BLOCK = Regex("(?<![\\w])@(\\w*)$")
private val ATTRIBUTE_PREFIX = Regex("(?<=\\s)(@?[A-Za-z_][\\w:-]*|@)?$")
private val ATTRIBUTE_NAME = Regex("(?<=\\s)@?[A-Za-z_][\\w:-]*")
private val TAG = Regex("<(/?)([A-Za-z][\\w-]*)((?:\"[^\"]*\"|'[^']*'|\\{(?:[^{}]|\\{[^{}]*\\})*\\}|[^<>\"'{}])*?)(/?)>")

/** Whether [offset] is in the content of a `<script>` or `<style>` block. */
internal fun inRawBlock(content: String, offset: Int) =
	SCRIPT_OR_STYLE.findAll(content).any { match -> match.groups[2]!!.range.let { offset >= it.first && offset <= it.last + 1 } }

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

internal fun cursorContext(source: LitheSource, offset: Int): CursorContext? {
	val content = source.content
	if (inRawBlock(content, offset)) return null
	val before = content.substring(0, offset)

	TAG_NAME.find(before)?.let { match ->
		val name = match.groups[1]?.value.orEmpty()
		val closing = if (match.value.startsWith("</")) unclosed(content, match.range.first) else null
		return CursorContext.TagName(Span(offset - name.length, offset), closing)
	}
	openTag(content, offset)?.let { tag ->
		if (tag.inValue) return null
		val prefix = ATTRIBUTE_PREFIX.find(tag.attributes) ?: return null
		val present = ATTRIBUTE_NAME.findAll(tag.attributes.substring(0, prefix.range.first)).mapTo(HashSet()) { it.value }
		return CursorContext.AttributeName(Span(offset - prefix.value.length, offset), tag.name, present)
	}
	return BLOCK.find(before)?.let { CursorContext.BlockName(Span(offset - it.groupValues[1].length, offset)) }
}
