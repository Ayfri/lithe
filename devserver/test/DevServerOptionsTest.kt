package io.github.ayfri.lithe.devserver

import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DevServerOptionsTest {
	private val dir = Files.createTempDirectory("lithe-options")

	private fun message(vararg args: String) = assertFailsWith<IllegalArgumentException> { DevServerOptions.parse(args.toList(), dir) }.message

	@Test
	fun invalidOptionsAreExplained() {
		assertEquals("--port must be a number from 0 to 65535, got abc", message("--root", ".", "--port", "abc"))
		assertEquals("--port must be a number from 0 to 65535, got 70000", message("--root", ".", "--port", "70000"))
		assertEquals("--debounce must be a number from 0 to 60000, got -1", message("--root", ".", "--debounce", "-1"))
		assertEquals("Missing value for --root", message("--root", "--module", "x"))
		assertEquals("Missing value for --port", message("--root", ".", "--port"))
		assertEquals("Unknown option: --nope", message("--nope", "x"))
		assertEquals("Pass --module or --root", message())
	}

	@Test
	fun ipv6HostIsBracketed() {
		assertEquals("[::1]", DevServerOptions.parse(listOf("--root", ".", "--host", "::1"), dir).host)
	}

	@Test
	fun dependenciesAreFollowedByRelativePathOnly() {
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
		assertEquals(listOf(app, lib, core), moduleDirs(app).toList())
	}
}
