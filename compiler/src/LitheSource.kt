package io.github.ayfri.lithe.compiler

import io.github.ayfri.lithe.compiler.editor.readOutline

/** A `.lithe` component file, the input of the compiler, which turns it into a generated `.kt` source holding the function of the component. */
data class LitheSource(val path: String, val text: String) {
	/** `Counter.lithe` gives the component `Counter`, like a `.svelte` file name gives its component name. */
	val componentName = path.substringAfterLast('/').substringAfterLast('\\').removeSuffix(".lithe")

	/** The text without BOM and with `\n` line ends, every offset and span of the compiler points into it. Line numbers match the original text. */
	val content = text.removePrefix(Char(0xFEFF).toString()).replace("\r\n", "\n").replace('\r', '\n')

	/** The path with `/` separators, the stable identity of the component for hot reload. */
	val id = path.replace('\\', '/')

	/** The folders after the first path segment, like a Kotlin package: `src/ui/Counter.lithe` is `ui`, `src/Counter.lithe` is the root package. */
	val packageName = id.split('/').drop(1).dropLast(1).joinToString(".")

	/** The name of the component with its package, which names its island in the page. */
	val qualifiedName get() = qualified(packageName, componentName)

	/** Where each line of [content] starts. */
	val lineStarts by lazy { listOf(0) + content.indices.filter { content[it] == '\n' }.map { it + 1 } }

	/**
	 * What the parser reads of the file, errors left to the compiler. Editor features ask for it and for [outline] many times per request, and re-reading
	 * the file each time was most of their cost.
	 */
	internal val tree by lazy { MarkupParser(this, Diagnostics(this)).parse() }

	internal val outline by lazy { readOutline(this) }

	/** The `<page />` of the file, which only the pages of a Kobweb site read. */
	val page: PageOptions? get() = tree.page

	/** Line and column of [offset], 1-based, columns counted in UTF-16 units (a tab is one column). */
	fun position(offset: Int): Position {
		val line = lineStarts.binarySearch(offset).let { if (it >= 0) it else -it - 2 }
		return Position(line + 1, offset - lineStarts[line] + 1)
	}
}
