package io.github.ayfri.lithe.intellij

import com.intellij.openapi.project.ProjectManager
import com.intellij.testFramework.junit5.TestApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.io.path.exists

/** What the plugin ships beside its jars is found from the class loader of the IDE, which gives the classes of a plugin no code source. */
@TestApplication
class PluginFilesTest {
	@Test
	fun theServerAndTheGrammarAreInTheFolderOfThePlugin() {
		for (file in listOf("server/lithe-lsp.jar", "textmate/lithe/package.json", "textmate/lithe/syntaxes/lithe.tmLanguage.json")) {
			assertTrue(pluginPath.resolve(file).exists(), "$pluginPath has no $file")
		}
	}

	@Test
	fun theServerStartsWithTheRuntimeOfTheIde() {
		val command = LitheLspClientDescriptor(ProjectManager.getInstance().defaultProject).createCommandLine()
		assertEquals(ideJava().toString(), command.exePath)
		assertEquals(listOf("-jar", pluginPath.resolve("server/lithe-lsp.jar").toString(), "--stdio"), command.parametersList.list)
	}
}
