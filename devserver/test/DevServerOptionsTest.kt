package io.github.ayfri.lithe.devserver

import java.nio.file.Files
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
}
