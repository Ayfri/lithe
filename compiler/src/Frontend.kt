package io.github.ayfri.lithe.compiler

/**
 * The result of the front end: the tree, the statements of the script, and the errors and warnings of every phase in source order. The tree is only
 * usable when [diagnostics] holds no error.
 */
class ParseResult(val file: LitheFile, val diagnostics: List<Diagnostic>, val script: List<Statement>)

/** Parses [source], checks it and collapses its whitespace. [states] is what the Kotlin of the build declares, for the bindings. */
fun parse(source: LitheSource, states: StateDeclarations = StateDeclarations()): ParseResult {
	val diagnostics = Diagnostics(source)
	val analyzer = Analyzer(source, diagnostics, states)
	val file = analyzer.analyze(MarkupParser(source, diagnostics).parse())
	return ParseResult(file.copy(markup = collapse(file.markup, WhitespaceContext.Block)), diagnostics.list, analyzer.script)
}
