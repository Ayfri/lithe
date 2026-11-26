package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class ComponentsTest : ExampleTest("examples/features/components", styled = true) {
	private fun Page.badges() = string(
		"[...document.querySelectorAll('.badge')].map(b => [b.textContent, b.className.replace(/ l-\\w+/, ''), b.dataset.tone, b.dataset.count ?? ''].join(',')).join(';')",
	)

	@Test
	fun propsEventsAndChildrenFlowBetweenComponents() = page {
		assertEquals("default,badge info,info,;custom info,badge info strong,info,;object,badge warn,warn,2", badges())
		click("#pick")
		assertEquals("Selected: Users", text("#selected"))
		click("tbody tr:nth-child(3) td")
		assertEquals("Selected: Grace", text("#selected"))

		click("#grow")
		assertEquals("default,badge info,info,;custom ok,badge ok strong,ok,;object,badge warn,warn,3", badges())
		assertEquals("Pick one of 3", text("#intro"))
		assertEquals("NameLength|Ada3|Grace5|Linus5", string("[...document.querySelectorAll('tr')].map(row => row.textContent).join('|')"))
		assertEquals("ADAGRACELINUS", text("#listing"))
	}
}
