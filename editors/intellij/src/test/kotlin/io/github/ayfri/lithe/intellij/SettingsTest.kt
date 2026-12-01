package io.github.ayfri.lithe.intellij

import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.options.ConfigurableEP
import com.intellij.openapi.project.ProjectManager
import com.intellij.testFramework.junit5.TestApplication
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.io.path.Path

@TestApplication
class SettingsTest {
	private val settings = LitheSettings.getInstance()

	private fun command() = LitheLspClientDescriptor(ProjectManager.getInstance().defaultProject).createCommandLine()

	@AfterEach
	fun reset() {
		settings.state.javaHome = ""
		settings.state.serverJar = ""
	}

	@Test
	fun withoutSettingsTheServerRunsOnTheRuntimeOfTheIdeAndTheJarOfThePlugin() {
		assertEquals(ideJava().toString(), command().exePath)
		assertEquals(pluginPath.resolve("server/lithe-lsp.jar").toString(), command().parametersList.list[1])
	}

	@Test
	fun aJdkAndAJarOfTheSettingsTakeTheirPlace() {
		settings.state.javaHome = Path("jdks", "temurin-25").toString()
		settings.state.serverJar = Path("servers", "lithe.jar").toString()
		val command = command()
		assertEquals(Path("jdks", "temurin-25", "bin", javaFile()).toString(), command.exePath)
		assertEquals(listOf("-jar", Path("servers", "lithe.jar").toString(), "--stdio"), command.parametersList.list)
	}

	@Test
	fun aBlankValueMeansTheDefault() {
		settings.state.javaHome = "  "
		settings.state.serverJar = ""
		assertEquals(ideJava().toString(), command().exePath)
	}

	@Test
	fun thePageIsUnderLanguagesAndFrameworks() {
		val page = ExtensionPointName<ConfigurableEP<*>>("com.intellij.applicationConfigurable").extensionList.single { it.id == "io.github.ayfri.lithe.settings" }
		assertEquals("language", page.parentId)
		assertTrue(page.displayName == "Lithe")
	}
}
