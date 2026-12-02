package io.github.ayfri.lithe.compiler

/**
 * With source maps, the emitter writes marks into the Kotlin it builds, which [mapped] takes out again: they travel with a piece of code through every
 * string it ends up in, so its place in the output needs no bookkeeping. They are control characters, which Kotlin code has no use for.
 */
private const val COPY_START = '\u0001'
private const val NUMBER_END = '\u0002'
private const val COPY_END = '\u0003'
private const val ORIGIN = '\u0004'

/** [code] copied from the source at [offset], so every column of it maps back to its own. */
internal fun mark(code: String, offset: Int) = "$COPY_START$offset$NUMBER_END$code$COPY_END"

/** Tells that the line it is on, and the ones after it, come from the source at [offset]. */
internal fun originMark(offset: Int) = "$ORIGIN$offset$NUMBER_END"

/** Where each place of a generated Kotlin file comes from in its `.lithe` source. */
class SourceMap internal constructor(private val source: LitheSource, private val lines: List<Line>) {
	/** [origin] is the offset behind what no [copies] cover. */
	internal class Line(val origin: Int, val copies: List<Copy>)

	/** The [length] characters from [column] on are the source ones from [offset] on. */
	internal class Copy(val column: Int, val offset: Int, var length: Int = 0)

	/** The [length] characters from the 0-based [column] of the 0-based [line] of the generated file are the source ones from [offset] on. */
	class Segment(val line: Int, val column: Int, val length: Int, val offset: Int)

	/** Every copy of the source in the generated file, which an editor maps its positions with without asking again. */
	fun segments(): List<Segment> = lines.flatMapIndexed { index, line -> line.copies.map { Segment(index, it.column, it.length, it.offset) } }

	/** The place of the source behind the 1-based [line] and [column] of the generated file. */
	fun position(line: Int, column: Int): Position {
		val generated = lines.getOrNull(line - 1) ?: return source.position(0)
		val index = column - 1
		val copy = generated.copies.lastOrNull { index >= it.column && index <= it.column + it.length }
		return source.position(if (copy == null) generated.origin else copy.offset + index - copy.column)
	}

	/**
	 * The 1-based line and column of the generated file where the source at [offset] is copied, or null when no code copies it, like markup. A piece of the
	 * source copied several times gives its first copy, the one an editor asks the Kotlin of a script or an expression about.
	 */
	fun generated(offset: Int): Position? {
		for ((index, line) in lines.withIndex()) {
			val copy = line.copies.firstOrNull { offset >= it.offset && offset <= it.offset + it.length } ?: continue
			return Position(index + 1, copy.column + offset - copy.offset + 1)
		}
		return null
	}
}

/** The Kotlin of [marked] without its marks, and where it comes from in [source]. */
internal fun mapped(marked: String, source: LitheSource): Pair<String, SourceMap> {
	val code = StringBuilder(marked.length)
	val lines = ArrayList<SourceMap.Line>()
	var copies = ArrayList<SourceMap.Copy>()
	var origin = 0
	var column = 0
	/** The source offset of the next character of the code being copied, -1 outside of copied code. */
	var copied = -1
	var index = 0
	while (index < marked.length) {
		/** The characters up to the next mark or line end go as one run, which is most of the file. */
		var end = index
		while (end < marked.length && marked[end] > ORIGIN && marked[end] != '\n') end++
		if (end > index) {
			val length = end - index
			code.append(marked, index, end)
			column += length
			if (copied >= 0) {
				copied += length
				copies.last().length += length
			}
		}
		if (end == marked.length) break
		index = end + 1
		when (val char = marked[end]) {
			COPY_START, ORIGIN -> {
				val after = marked.indexOf(NUMBER_END, index)
				val offset = marked.substring(index, after).toInt()
				index = after + 1
				if (char == ORIGIN) origin = offset else {
					copied = offset
					copies.add(SourceMap.Copy(column, offset))
				}
			}
			COPY_END -> copied = -1
			else -> {
				code.append(char)
				lines.add(SourceMap.Line(origin, copies))
				copies = ArrayList()
				column = 0
				if (copied >= 0) copies.add(SourceMap.Copy(0, ++copied))
			}
		}
	}
	return code.toString() to SourceMap(source, lines)
}
