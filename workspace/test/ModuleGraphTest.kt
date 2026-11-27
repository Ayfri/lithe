package io.github.ayfri.lithe.workspace

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ModuleGraphTest {
	private val dir = Files.createTempDirectory("lithe-modules")

	@Test
	fun modulesComeDependenciesFirstFollowingRelativePathsOnly() {
		val app = dir.resolve("app").createDirectories()
		val lib = dir.resolve("lib").createDirectories()
		val core = dir.resolve("core").createDirectories()
		app.resolve("module.yaml").writeText(
			"""
			product: js/app

			dependencies:
			  - ../lib
			  - org.example:thing:1.0

			test-dependencies:
			  - ../ignored
			""".trimIndent()
		)
		lib.resolve("module.yaml").writeText("dependencies:\n  - ../core: exported\n  - ../app\n")
		core.resolve("module.yaml").writeText("product: jvm/lib\n")
		assertEquals(listOf(core, lib, app), loadModules(app).map { it.dir })
	}

	@Test
	fun aDirectoryWithoutModuleFileIsNotAModule() {
		assertEquals("${dir.resolve("none")} has no module.yaml", assertFailsWith<IllegalArgumentException> { loadModules(dir.resolve("none")) }.message)
	}

	@Test
	fun moduleKindAndSourcesFollowTheToolchainLayout() {
		val lib = dir.resolve("lib").createDirectories()
		lib.resolve("module.yaml").writeText("product:\n  type: kmp/lib\n  platforms: [jvm, js]\n\nsettings:\n  compose: enabled\n")
		lib.resolve("src/ui").createDirectories()
		lib.resolve("src/Nodes.kt").writeText("")
		lib.resolve("src/ui/Button.kt").writeText("")
		lib.resolve("src@js").createDirectories()
		lib.resolve("src@js/Dom.kt").writeText("")
		lib.resolve("src@jvm").createDirectories()
		lib.resolve("src@jvm/Html.kt").writeText("")
		lib.resolve("src/notes.txt").writeText("")
		val app = dir.resolve("app").createDirectories()
		app.resolve("module.yaml").writeText("product: js/app\n")
		app.resolve("src").createDirectories()
		app.resolve("src/main.kt").writeText("")

		val library = loadModules(lib).single()
		assertEquals(true, library.compose)
		assertEquals(listOf("Button.kt", "Dom.kt", "Nodes.kt"), library.sources("js").map { it.fileName.toString() }.sorted())
		assertEquals(listOf("Button.kt", "Html.kt", "Nodes.kt"), library.sources("jvm").map { it.fileName.toString() }.sorted())
		val (flag, common) = library.multiplatformArguments
		assertEquals("-Xmulti-platform", flag)
		assertEquals(listOf("Button.kt", "Nodes.kt"), common.removePrefix("-Xcommon-sources=").split(',').map { Path.of(it).fileName.toString() }.sorted())

		val application = loadModules(app).single()
		assertEquals(false, application.compose)
		assertEquals(emptyList(), application.multiplatformArguments)
	}

	@Test
	fun sourceStampMovesWhenAFileChanges() {
		val app = dir.resolve("app").createDirectories()
		app.resolve("module.yaml").writeText("product: js/app\n")
		app.resolve("src").createDirectories()
		val main = app.resolve("src/main.kt")
		main.writeText("fun main() {}")
		val module = loadModules(app).single()
		val before = module.stamp()
		assertEquals(before, module.stamp())
		main.writeText("fun main() { println() }")
		assertEquals(false, before == loadModules(app).single().stamp())
	}
}
