package io.github.ayfri.lithe.intellij

import com.intellij.ide.fileTemplates.FileTemplateManager
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.testFramework.junit5.TestApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@TestApplication
class NewComponentTest {
	@Test
	fun theTemplateIsAComponentThatCompilesToAPage() {
		val template = FileTemplateManager.getDefaultInstance().getInternalTemplate(COMPONENT_TEMPLATE)
		assertEquals("lithe", template.extension)
		for (part in listOf("<script kotlin>", "var count by state(start)", "<button onclick { count++ }>{count}</button>", "<style>")) assertTrue(part in template.text, part)
	}

	@Test
	fun theActionIsInTheNewMenu() {
		val action = ActionManager.getInstance().getAction("Lithe.NewComponent")
		assertNotNull(action)
		assertTrue(action is NewLitheComponentAction)
	}

	@Test
	fun aComponentNameIsAnIdentifierWithAnUppercaseFirstLetter() {
		for (name in listOf("Counter", "TodoList", "Item2", "A")) assertTrue(isComponentName(name), name)
		for (name in listOf("counter", "2Items", "Todo List", "", "To-do", "_Item")) assertFalse(isComponentName(name), name)
	}
}
