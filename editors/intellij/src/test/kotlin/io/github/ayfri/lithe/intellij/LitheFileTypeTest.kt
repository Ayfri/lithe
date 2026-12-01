package io.github.ayfri.lithe.intellij

import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.highlighter.EditorHighlighter
import com.intellij.openapi.editor.highlighter.HighlighterIterator
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase

private const val COUNTER = "<script kotlin>\n\tvar count by state(0)\n</script>\n\n<button @click={count++}>{count}</button>\n"

class LitheFileTypeTest : BasePlatformTestCase() {
	/** The text of each token the highlighter of the editor reads, with the name of its type. */
	private fun tokens(highlighter: EditorHighlighter, text: String): List<Pair<String, String>> {
		val iterator: HighlighterIterator = highlighter.createIterator(0)
		val found = ArrayList<Pair<String, String>>()
		while (!iterator.atEnd()) {
			found += text.substring(iterator.start, iterator.end) to iterator.tokenType.toString()
			iterator.advance()
		}
		return found
	}

	fun testTheExtensionBelongsToTheLitheFileType() {
		assertSame(LitheFileType, FileTypeManager.getInstance().getFileTypeByFileName("Counter.lithe"))
	}

	fun testTheGrammarOfTheBundleHighlightsLitheFiles() {
		val file = myFixture.configureByText("Counter.lithe", COUNTER)
		val found = tokens((myFixture.editor as EditorEx).highlighter, file.text)
		assertTrue("$found", found.any { it.first == "button" && "entity.name.tag" in it.second })
		assertTrue("$found", found.any { it.first == "count" && "meta.embedded.expression.lithe" in it.second })
	}
}
