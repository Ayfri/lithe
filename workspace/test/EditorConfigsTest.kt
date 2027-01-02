package io.github.ayfri.lithe.workspace

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createParentDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals

class EditorConfigsTest {
	@TempDir
	lateinit var folder: Path

	private fun write(path: String, text: String) = folder.resolve(path).createParentDirectories().writeText(text.trimIndent())

	private fun suppressed(path: String) = EditorConfigs().suppressed(folder.resolve(path))

	@Test
	fun theLastSectionThatMatchesWins() {
		write(
			".editorconfig",
			"""
			root = true

			[*]
			indent_style = tab

			# Names as `@Suppress` takes them.
			[*.{kt,lithe}]
			lithe_suppress = unused-prop, unknown-role

			[src/old/**.lithe]
			lithe_suppress = click-without-keyboard

			[src/new/*.lithe]
			lithe_suppress =
			""",
		)
		assertEquals(setOf("unused-prop", "unknown-role"), suppressed("App.lithe"))
		assertEquals(setOf("unused-prop", "unknown-role"), suppressed("src/ui/deep/Card.lithe"))
		assertEquals(setOf("click-without-keyboard"), suppressed("src/old/deep/Card.lithe"))
		assertEquals(emptySet(), suppressed("src/new/Card.lithe"))
		assertEquals(emptySet(), suppressed("src/Card.html"))
	}

	@Test
	fun theClosestFileThatSetsItWinsUpToTheRoot() {
		write(".editorconfig", "root = true\n[*.lithe]\nlithe_suppress = unused-prop")
		write("app/.editorconfig", "[*.lithe]\nindent_size = 2")
		write("app/legacy/.editorconfig", "[*.lithe]\nlithe_suppress = unknown-role")
		write("other/.editorconfig", "root = true")
		folder.resolve("none").createDirectories()
		assertEquals(setOf("unused-prop"), suppressed("app/src/A.lithe"))
		assertEquals(setOf("unknown-role"), suppressed("app/legacy/A.lithe"))
		assertEquals(emptySet(), suppressed("other/A.lithe"))
		assertEquals(setOf("unused-prop"), suppressed("none/A.lithe"))
	}
}
