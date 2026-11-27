package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class ComponentsTest : ExampleTest("examples/features/components", styled = true) {
	private fun Page.badges() = string(
		"[...document.querySelectorAll('.badge')].map(b => [b.textContent, b.className.replace(/ l-\\w+/, ''), b.dataset.tone, b.dataset.count ?? ''].join(',')).join(';')",
	)

	private fun Page.button(id: String) = string(
		"(b => [b.textContent, b.className, b.title, b.dataset.tone ?? '', b.type, b.disabled].join(','))(document.getElementById('$id'))",
	)

	@Test
	fun attributesWithoutAPropReachTheElementThatSpreadsThem() = page {
		assertEquals("Save 0,action,Save ,info,button,false", button("save"))
		assertEquals("Send 0,primary,,,button,true", button("send"))
		click("#save")
		assertEquals("Saves: 1", text("#saves"))
		click("#pick")
		click("#grow")
		assertEquals("Save 1,action,Save Users,ok,button,false", button("save"), "the listeners of both components ran and the values follow")
		assertEquals("Send 0,primary,,,button,false", button("send"))
		click("#submit")
		assertEquals("Submit 1,action,,,button,false", button("submit"), "a component passes its whole rest prop on")
		assertEquals("Saves: 2", text("#saves"))
		assertEquals("--tone:ok", string("document.getElementById('submit').getAttribute('style')"), "a style given to a rest prop follows the state")
	}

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
