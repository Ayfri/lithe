package io.github.ayfri.lithe.compiler

/** The result of the front end: the tree, and the errors of every phase in source order. The tree is only usable when [diagnostics] is empty. */
class ParseResult(val file: LitheFile, val diagnostics: List<Diagnostic>)

/** Parses [source], checks it and collapses its whitespace. */
fun parse(source: LitheSource): ParseResult {
	val diagnostics = Diagnostics(source)
	val file = Analyzer(source, diagnostics).analyze(MarkupParser(source, diagnostics).parse())
	return ParseResult(file.copy(markup = collapse(file.markup, WhitespaceContext.Block)), diagnostics.list)
}
