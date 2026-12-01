package io.github.ayfri.lithe.intellij

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlin.io.path.exists

/** What the plugin ships beside its jars is found from the class loader of the IDE, which gives the classes of a plugin no code source. */
class PluginFilesTest : BasePlatformTestCase() {
	fun testTheServerAndTheGrammarAreInTheFolderOfThePlugin() {
		assertTrue("$pluginPath", pluginPath.resolve("server/lithe-lsp.jar").exists())
		assertTrue("$pluginPath", pluginPath.resolve("textmate/lithe/package.json").exists())
		assertTrue("$pluginPath", pluginPath.resolve("textmate/lithe/syntaxes/lithe.tmLanguage.json").exists())
	}

	fun testTheServerStartsWithTheRuntimeOfTheIde() {
		val command = LitheLspClientDescriptor(project).createCommandLine()
		assertEquals(javaExecutable(), command.exePath)
		assertEquals(listOf("-jar", pluginPath.resolve("server/lithe-lsp.jar").toString(), "--stdio"), command.parametersList.list)
	}
}
