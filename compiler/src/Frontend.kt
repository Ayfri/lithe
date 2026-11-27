package io.github.ayfri.lithe.compiler

/**
 * The result of the front end: the tree, the statements of the script, and the errors and warnings of every phase in source order. The tree is only
 * usable when [diagnostics] holds no error.
 */
class ParseResult(val file: LitheFile, val diagnostics: List<Diagnostic>, val script: List<Statement>)

/**
 * Parses [source], checks it and collapses its whitespace. [states] is what the Kotlin of the build declares, for the bindings, [comments] keeps the
 * HTML comments of the markup, and [components] is the [componentIndex] of the build, for rest props.
 */
fun parse(
	source: LitheSource,
	states: StateDeclarations = StateDeclarations(),
	comments: Boolean = true,
	components: Map<String, ComponentProps?> = emptyMap(),
): ParseResult {
	val diagnostics = Diagnostics(source)
	val analyzer = Analyzer(source, diagnostics, states, components)
	val file = analyzer.analyze(MarkupParser(source, diagnostics).parse())
	/** Before the whitespace collapses, so the texts around a comment join like it was never there. */
	val markup = if (comments) file.markup else withoutComments(file.markup)
	return ParseResult(file.copy(markup = collapse(markup, WhitespaceContext.Block)), diagnostics.list, analyzer.script)
}

private fun withoutComments(nodes: List<Node>): List<Node> = nodes.filterNot { it is CommentNode }.map { it.withChildren(::withoutComments) }
