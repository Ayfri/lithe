package io.github.ayfri.lithe.lsp

import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.Span
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val BOM = Char(0xFEFF)

/**
 * Between the offsets of the compiler and the positions of the protocol, 0-based lines and UTF-16 units. The compiler drops the byte order mark, which the
 * editor counts on the first line.
 */
class Positions(private val source: LitheSource) {
	private val lineStarts = listOf(0) + source.content.indices.filter { source.content[it] == '\n' }.map { it + 1 }
	private val bom = if (source.text.startsWith(BOM)) 1 else 0

	fun position(offset: Int): JsonObject {
		val position = source.position(offset)
		return buildJsonObject {
			put("line", position.line - 1)
			put("character", position.column - 1 + if (position.line == 1) bom else 0)
		}
	}

	fun range(span: Span) = buildJsonObject {
		put("start", position(span.start))
		put("end", position(span.end))
	}

	/** The offset of a position of the editor, kept inside the file and its line. */
	fun offset(line: Int, character: Int): Int {
		if (line >= lineStarts.size) return source.content.length
		val start = lineStarts[line]
		val end = lineStarts.getOrNull(line + 1)?.let { it - 1 } ?: source.content.length
		return (start + character - if (line == 0) bom else 0).coerceIn(start, end)
	}
}
