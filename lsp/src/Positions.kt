package io.github.ayfri.lithe.lsp

import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.Span

private val BOM = Char(0xFEFF)

/**
 * Between the offsets of the compiler and the positions of the protocol, 0-based lines and UTF-16 units. The compiler drops the byte order mark, which the
 * editor counts on the first line.
 */
class Positions(private val source: LitheSource) {
	private val lineStarts = listOf(0) + source.content.indices.filter { source.content[it] == '\n' }.map { it + 1 }
	private val bom = if (source.text.startsWith(BOM)) 1 else 0

	val lines get() = lineStarts.size

	fun position(offset: Int): Position {
		val position = source.position(offset)
		return Position(position.line - 1, position.column - 1 + if (position.line == 1) bom else 0)
	}

	fun range(span: Span) = Range(position(span.start), position(span.end))

	/** The offset of a position of the editor, kept inside the file and its line. */
	fun offset(position: Position): Int {
		if (position.line >= lineStarts.size) return source.content.length
		val start = lineStarts[position.line]
		val end = lineStarts.getOrNull(position.line + 1)?.let { it - 1 } ?: source.content.length
		return (start + position.character - if (position.line == 0) bom else 0).coerceIn(start, end)
	}

	fun span(range: Range) = Span(offset(range.start), offset(range.end))
}
