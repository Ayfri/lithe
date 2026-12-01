package io.github.ayfri.lithe.intellij

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.util.SystemInfo
import com.intellij.testFramework.junit5.TestApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

@TestApplication
class DevServerTest {
	private val wrapper = if (SystemInfo.isWindows) "kotlin.bat" else "kotlin"

	/** A toolchain project with the dev server, and a module with a page. */
	private fun project(root: Path, modules: String = "  - devserver\n  - examples/todo\n"): Path {
		root.resolve("project.yaml").writeText("modules:\n$modules")
		root.resolve(wrapper).writeText("")
		root.resolve("examples/todo/src").createDirectories()
		root.resolve("examples/todo/module.yaml").writeText("product: jvm/app\n")
		return root.resolve("examples/todo/src/App.lithe").also { it.writeText("<p />") }
	}

	@Test
	fun theServerOfTheModuleOfTheOpenFileRunsFromTheRootOfTheProject(@TempDir root: Path) {
		val command = devServerCommand(project(root))!!.commandLine()
		assertEquals(root.resolve(wrapper).toString(), command.exePath)
		assertEquals(listOf("run", "-m", "devserver", "--", "--module", "examples/todo", "--project", root.toString()), command.parametersList.list)
		assertEquals(root.toFile(), command.workDirectory)
	}

	@Test
	fun aFileDeepInTheModuleServesTheSameModule(@TempDir root: Path) {
		project(root)
		val deep = root.resolve("examples/todo/src/ui/parts").createDirectories().resolve("Row.lithe").also { it.writeText("<li />") }
		assertEquals(root.resolve("examples/todo"), devServerCommand(deep)!!.module)
	}

	@Test
	fun withoutADevServerInTheProjectThereIsNothingToRun(@TempDir root: Path) {
		assertNull(devServerCommand(project(root, "  - examples/todo\n")))
	}

	@Test
	fun aFileOutsideAModuleHasNoServer(@TempDir root: Path) {
		project(root)
		assertNull(devServerCommand(root.resolve("README.md").also { it.writeText("") }))
	}

	@Test
	fun theActionIsInTheToolsMenu() {
		val action = ActionManager.getInstance().getAction("Lithe.RunDevServer")
		assertNotNull(action)
		assertTrue(action is RunDevServerAction)
	}
}
