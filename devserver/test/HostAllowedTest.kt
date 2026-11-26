package io.github.ayfri.lithe.devserver

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HostAllowedTest {
	@Test
	fun loopbackNamesAreAllowedWithAndWithoutPort() {
		listOf("localhost", "LOCALHOST:8080", "127.0.0.1:8080", "[::1]", "[::1]:8080").forEach {
			assertTrue(hostAllowed(it, "127.0.0.1"), it)
		}
	}

	@Test
	fun otherHostsAreRejectedUnlessBoundToThem() {
		listOf("evil.example", "evil.example:8080", "127.0.0.1.evil.example", null).forEach {
			assertFalse(hostAllowed(it, "127.0.0.1"), it.toString())
		}
		assertTrue(hostAllowed("192.168.1.5:8080", "192.168.1.5"))
	}

	@Test
	fun ipv6BindAddressIsComparedWithItsBrackets() {
		assertTrue(hostAllowed("[fe80::1]:8080", "fe80::1"))
		assertTrue(hostAllowed("[fe80::1]", "[fe80::1]"))
		assertFalse(hostAllowed("[fe80::2]:8080", "fe80::1"))
	}

	@Test
	fun everyWildcardBindAllowsAnyHost() {
		listOf("0.0.0.0", "::", "[::]", "0:0:0:0:0:0:0:0").forEach {
			assertTrue(hostAllowed("evil.example", it), it)
		}
		assertTrue(hostAllowed(null, "::"))
	}
}
