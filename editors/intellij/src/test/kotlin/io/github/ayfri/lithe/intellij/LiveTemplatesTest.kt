package io.github.ayfri.lithe.intellij

import com.intellij.codeInsight.template.TemplateActionContext
import com.intellij.codeInsight.template.impl.TemplateSettings
import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.ProjectManager
import com.intellij.psi.PsiFileFactory
import com.intellij.testFramework.junit5.TestApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@TestApplication
class LiveTemplatesTest {
	private val templates = TemplateSettings.getInstance().templates.filter { it.groupName == "Lithe" }

	private val context = LitheTemplateContext()

	private fun inContext(name: String) = runReadAction {
		val file = PsiFileFactory.getInstance(ProjectManager.getInstance().defaultProject).createFileFromText(name, PlainTextFileType.INSTANCE, "")
		context.isInContext(TemplateActionContext.create(file, null, 0, 0, false))
	}

	@Test
	fun theTemplatesOfTheDocumentationAreThere() {
		assertEquals(
			listOf("@await", "@for", "@fun", "@if", "@try", "@when", "derived", "effect", "mount", "prop", "script", "state", "style"),
			templates.map { it.key }.sorted(),
		)
	}

	@Test
	fun theyAreExpandedInLitheFilesOnly() {
		/** Each template of the file belongs to the context of the plugin, the one registered with the id the file names. */
		val file = LiveTemplatesTest::class.java.classLoader.getResourceAsStream("liveTemplates/Lithe.xml")!!.readAllBytes().decodeToString()
		assertEquals(templates.size, Regex("<option name=\"LITHE\" value=\"true\"").findAll(file).count())
		assertTrue(inContext("Counter.lithe"))
		assertFalse(inContext("Counter.kt"))
		assertFalse(inContext("lithe.txt"))
	}

	@Test
	fun theBlocksHaveTheShapeOfTheDocumentation() {
		fun text(key: String) = templates.single { it.key == key }.string
		assertEquals("@for (\$ITEM\$ in \$ITEMS\$, key = \$ITEM\$.\$KEY\$) {\n\t\$END\$\n}", text("@for"))
		assertEquals("@await (val \$NAME\$ = \$LOAD\$) {\n\t\$END\$\n}", text("@await"))
		assertEquals("var \$NAME\$ by state(\$INITIAL\$)\$END\$", text("state"))
	}
}
