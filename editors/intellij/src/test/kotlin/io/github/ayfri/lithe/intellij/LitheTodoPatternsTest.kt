package io.github.ayfri.lithe.intellij

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.project.ProjectManager
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.search.PsiTodoSearchHelper
import com.intellij.testFramework.junit5.TestApplication
import org.jetbrains.plugins.textmate.TextMateFileType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@TestApplication
class LitheTodoPatternsTest {
	@Test
	fun onlyTheCommentsHoldTodos() {
		val text = "<script kotlin>\n\timport model.Todo\n\n\t// TODO load them\n\tval todos = listOf(Todo(1, \"a\"))\n</script>\n\n<!-- todo: a title -->\n<p>{todos.size}</p>\n"
		val found = runReadActionBlocking {
			/** A file of the TextMate type, which a `.lithe` file is in the editor. */
			val file = PsiFileFactory.getInstance(ProjectManager.getInstance().defaultProject).createFileFromText("App.lithe", TextMateFileType.INSTANCE, text)
			PsiTodoSearchHelper.getInstance(file.project).findTodoItemsLight(file).map { it.textRange.substring(text) }.sorted()
		}
		assertEquals(listOf("TODO load them", "todo: a title "), found)
	}
}
