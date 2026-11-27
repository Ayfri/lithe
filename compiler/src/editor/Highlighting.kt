package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.Span

/**
 * The semantic token types of the language server protocol Lithe uses, [protocolName] in its legend. HTML tags and attributes have none, so they keep the
 * colors of the editor's grammar: a semantic token paints over them, `type` in the plain text color in IntelliJ IDEA. Braces and operators have one,
 * because grammars don't all find the Kotlin of the markup.
 */
enum class TokenType(val protocolName: String) {
	Keyword("keyword"), Text("string"), Comment("comment"), Number("number"), Type("class"), Component("class"), Markup("function"),
	Annotation("decorator"), Variable("variable"), Parameter("parameter"), Property("property"), Function("function"), Method("method"),
	Operator("operator"),
}

/** [Reactive] is Lithe's own modifier, for a value the page follows. */
enum class TokenModifier(val protocolName: String) {
	Declaration("declaration"), Readonly("readonly"), Modification("modification"), Reactive("reactive"),
}

/** One colored piece of a single line. */
data class Token(val span: Span, val type: TokenType, val modifiers: Set<TokenModifier> = emptySet())

/** The tokens of the file, in order, without overlap and each on one line, which the protocol asks for. */
fun tokens(index: FileIndex): List<Token> {
	val content = index.file.content
	var end = 0
	return buildList {
		for (token in index.tokens.sortedWith(compareBy<Token> { it.span.start }.thenByDescending { it.span.end })) {
			if (token.span.start < end) continue
			end = token.span.end
			var from = token.span.start
			while (from < end) {
				val line = content.indexOf('\n', from).let { if (it < 0 || it > end) end else it }
				if (line > from) add(token.copy(span = Span(from, line)))
				from = line + 1
			}
		}
	}
}
