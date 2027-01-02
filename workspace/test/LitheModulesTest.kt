package io.github.ayfri.lithe.workspace

import java.nio.file.Files
import java.nio.file.attribute.FileTime
import kotlin.io.path.createDirectories
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class LitheModulesTest {
	private val app = Files.createTempDirectory("lithe-files").resolve("app").createDirectories()

	@Test
	fun theFilesOfABuildAreReadAgainOnlyOnceTheirTimeOrSizeChanged() {
		app.resolve("module.yaml").writeText("product:\n  type: kmp/lib\n  platforms: [jvm, js]\n")
		val theme = app.resolve("src/Theme.kt").also { it.parent.createDirectories() }
		theme.writeText("const val GAP = 1\n")
		app.resolve("src/App.lithe").writeText("<p>a</p>\n")
		val modules = loadModules(app)
		val files = ModuleFiles()

		val first = LitheModules(modules, files = files)
		val second = LitheModules(modules, files = files)
		assertSame(first.sources.single().source, second.sources.single().source)
		assertEquals(setOf("GAP"), second.options(second.sources.single()).constants)

		/** The same size, so only the time tells the edit. */
		val time = theme.getLastModifiedTime().toMillis()
		theme.writeText("const val GOP = 1\n")
		Files.setLastModifiedTime(theme, FileTime.fromMillis(time + 1000))
		val edited = LitheModules(modules, files = files)
		assertEquals(setOf("GOP"), edited.options(edited.sources.single()).constants)
		assertSame(first.sources.single().source, edited.sources.single().source)

		assertNotSame(first.sources.single().source, LitheModules(modules).sources.single().source)
	}
}
