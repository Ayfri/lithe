package io.github.ayfri.lithe.intellij

import com.intellij.openapi.editor.ex.util.LexerEditorHighlighter
import com.intellij.openapi.editor.highlighter.EditorHighlighterFactory
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.ProjectManager
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.junit5.TestApplication
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private const val COUNTER = "<script kotlin>\n\tvar count by state(0)\n</script>\n\n<button onclick { count++ }>{count}</button>\n"

@TestApplication
class LitheFileTypeTest {
	/** The text of each token the highlighter of the editor reads, with the name of its type. */
	private fun tokens(name: String, text: String): List<Pair<String, String>> {
		val file = LightVirtualFile(name, text)
		val highlighter = EditorHighlighterFactory.getInstance().createEditorHighlighter(ProjectManager.getInstance().defaultProject, file)
		highlighter.setText(text)
		val iterator = (highlighter as LexerEditorHighlighter).createIterator(0)
		val found = ArrayList<Pair<String, String>>()
		while (!iterator.atEnd()) {
			found += text.substring(iterator.start, iterator.end) to iterator.tokenType.toString()
			iterator.advance()
		}
		return found
	}

	@Test
	fun theExtensionBelongsToTheLitheFileType() {
		assertSame(LitheFileType, FileTypeManager.getInstance().getFileTypeByFileName("Counter.lithe"))
	}

	@Test
	fun theGrammarOfTheBundleHighlightsLitheFiles() {
		val found = tokens("Counter.lithe", COUNTER)
		assertTrue(found.any { it.first == "button" && "entity.name.tag" in it.second }, "$found")
		assertTrue(found.any { it.first == "count" && "meta.embedded.expression.lithe" in it.second }, "$found")
	}
}
