package io.github.ayfri.lithe.lsp

import java.net.URI
import java.nio.file.Path

/** A file the editor has open: its [uri] as the editor writes it, and the [text] and [version] it holds. */
class Document(val path: Path, val uri: String, var text: String, var version: Int) {
	/** Applies the changes of the editor in order, each to the result of the ones before it. */
	fun apply(changes: List<ContentChange>, version: Int) {
		for (change in changes) {
			val range = change.range
			text = if (range == null) change.text else text.replaceRange(offset(range.start), offset(range.end), change.text)
		}
		this.version = version
	}

	/** The index in the text of the editor, whose lines end with `\n`, `\r\n` or `\r`. */
	private fun offset(position: Position): Int {
		var at = 0
		repeat(position.line) {
			while (at < text.length && text[at] != '\n' && text[at] != '\r') at++
			if (at < text.length) at += if (text.startsWith("\r\n", at)) 2 else 1
		}
		var end = at
		while (end < text.length && text[end] != '\n' && text[end] != '\r') end++
		return minOf(at + position.character, end)
	}
}

/** Only files on disk are served, an untitled document has no module. */
fun pathOf(uri: String): Path? = URI(uri).takeIf { it.scheme == "file" }?.let { Path.of(it).normalize() }

/** The open documents, by path: an editor may write the URI of a file in more than one way. */
class Documents {
	private val open = LinkedHashMap<Path, Document>()

	val all: Collection<Document> get() = open.values
	val paths: Set<Path> get() = open.keys

	operator fun get(path: Path) = open[path]

	fun open(uri: String, text: String, version: Int): Document? {
		val path = pathOf(uri) ?: return null
		return Document(path, uri, text, version).also { open[path] = it }
	}

	fun close(uri: String): Document? = pathOf(uri)?.let(open::remove)

	/** The URI to name [path] with: the one of the editor for an open file. */
	fun uri(path: Path): String = open[path]?.uri ?: path.toUri().toString()
}
