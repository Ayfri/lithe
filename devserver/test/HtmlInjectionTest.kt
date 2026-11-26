package io.github.ayfri.lithe.devserver

import kotlin.test.Test
import kotlin.test.assertEquals

class HtmlInjectionTest {
	private val tag = clientTag("v1")

	@Test
	fun insertsBeforeClosingHead() {
		assertEquals("<head><title>x</title>$tag</head><body></body>", injectClient("<head><title>x</title></head><body></body>", "v1"))
	}

	@Test
	fun matchesClosingHeadCaseInsensitively() {
		assertEquals("<HEAD>$tag</HEAD>", injectClient("<HEAD></HEAD>", "v1"))
	}

	@Test
	fun appendsWithoutHeadAndKeepsTheDoctypeFirst() {
		val html = injectClient("<!doctype html><p>hi", "v1")
		assertEquals(0, html.indexOf("<!doctype"))
		assertEquals("<!doctype html><p>hi$tag", html)
	}
}
