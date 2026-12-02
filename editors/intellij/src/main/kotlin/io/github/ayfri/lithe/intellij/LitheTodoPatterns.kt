package io.github.ayfri.lithe.intellij

import com.intellij.lang.Language
import com.intellij.lexer.DelegateLexer
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.psi.PsiFile
import com.intellij.psi.impl.search.IndexPatternBuilder
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

private val COMMENT = IElementType("LITHE_COMMENT", Language.ANY)
private val CODE = IElementType("LITHE_CODE", Language.ANY)
private val COMMENTS = TokenSet.create(COMMENT)
private val COMMENT_COLORS = setOf(DefaultLanguageHighlighterColors.LINE_COMMENT, DefaultLanguageHighlighterColors.BLOCK_COMMENT, DefaultLanguageHighlighterColors.DOC_COMMENT)

/**
 * Where the TODO patterns of a `.lithe` file are looked for: the tokens its grammar colors as comments (`<!-- -->`, `//`, `/* */`). The TextMate plugin looks
 * through the whole text of its files otherwise, so the class `Todo` reads as a TODO from its name to the end of its line. Registered last: the search of the
 * IDE takes the last builder that gives a lexer, and the one of the TextMate plugin gives one for every TextMate file.
 */
internal class LitheTodoPatterns : IndexPatternBuilder {
	override fun getIndexingLexer(file: PsiFile): Lexer? {
		if (!file.name.endsWith(".lithe")) return null
		val virtual = file.viewProvider.virtualFile
		return CommentLexer(SyntaxHighlighterFactory.getSyntaxHighlighter(virtual.fileType, file.project, virtual) ?: return null)
	}

	override fun getCommentTokenSet(file: PsiFile) = COMMENTS

	override fun getCommentStartDelta(tokenType: IElementType?) = 0

	override fun getCommentEndDelta(tokenType: IElementType?) = 0
}

/** The lexer of the grammar, whose tokens are only told apart as comments or not, by the colors the grammar gives them. */
private class CommentLexer(private val highlighter: SyntaxHighlighter) : DelegateLexer(highlighter.highlightingLexer) {
	override fun getTokenType(): IElementType? = super.getTokenType()?.let { type -> if (highlighter.getTokenHighlights(type).any { it in COMMENT_COLORS }) COMMENT else CODE }
}
