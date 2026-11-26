package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class StylesTest : ExampleTest("examples/features/styles", styled = true) {
	private fun Page.style(selector: String, property: String, pseudo: String? = null) = string(
		"getComputedStyle(document.querySelector(${quote(selector)}), ${pseudo?.let(::quote) ?: "null"}).getPropertyValue(${quote(property)})",
	)

	@Test
	fun scopedRuntimeAndInlineStylesApply() = page {
		assertEquals("0px", style("body", "margin-top"))
		assertEquals("rgb(1, 2, 3)", style("#bar", "background-color"))
		assertEquals("3px", style("#bar", "border-top-width"))
		assertEquals("50px", style("#bar span", "width"))
		assertEquals("rgb(10, 20, 30)", style("#bar span", "background-color"))
		assertEquals("\"rgb(1, 2, 3)\"", style("#bar", "content", "::after"))
		assertEquals("rgb(0, 128, 0)", style("#scoped", "color"))
		assertEquals("6px", style("#scoped", "margin-top"))
		assertEquals("300", style("#scoped", "font-weight"))
		assertEquals("1px", style("#scoped", "letter-spacing"))
		assertEquals("rgb(10, 20, 30)", style("#inline", "color"))
		assertEquals("20px", style("#inline", "font-size"))
		assertEquals("10px", style("#inline", "margin-left"))
		assertEquals("3px", style("#map", "padding-left"))
		/** A child component is not styled by the selectors of its parent, `:global` reaches into it. */
		assertEquals("rgb(0, 0, 0)", style("#child", "color"))
		assertEquals("uppercase", style("#child em", "text-transform"))
		assertEquals("normal", style("#child em", "font-style"))

		click("#next")
		assertEquals("100px", style("#bar span", "width"))
		assertEquals("5px", style("#bar", "border-top-width"))
		assertEquals("rgb(40, 50, 60)", style("#bar span", "background-color"))
		assertEquals("700", style("#scoped", "font-weight"))
		assertEquals("rgb(40, 50, 60)", style("#inline", "color"))
		assertEquals("16px", style("#inline", "font-size"))
		assertEquals("20px", style("#inline", "margin-left"))
	}
}
