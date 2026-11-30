package io.github.ayfri.lithe.e2e

import kotlin.test.Test
import kotlin.test.assertEquals

class SvgTest : ExampleTest("examples/features/svg") {
	/** The namespace of each element under `#app` that [selector] finds, `html`, `svg` or `math`, and whether the browser draws it. */
	private fun Page.drawn(selector: String) = string(
		"[...document.querySelectorAll('#app $selector')].map(element => " +
			"element.namespaceURI.split('/').pop().replace('xhtml', 'html').replace('MathML', 'math') + (element.getBoundingClientRect().width > 0 ? '' : ' hidden')" +
			").join()",
	)

	@Test
	fun elementsCreatedInTheBrowserAreInTheNamespaceOfTheirPlace() = page {
		assertEquals("svg,svg", drawn("circle"))
		click("#add")
		assertEquals("svg,svg,svg", drawn("circle"))
		/** A static chunk of a component, a block in `<svg>`, and the text in it. */
		assertEquals("svg,svg,svg", drawn(".mark, .group, text"))
		assertEquals("math,math,math", drawn("mi, mo, mn"))
		/** The text elements of MathML hold HTML again. */
		assertEquals("html,html", drawn("mtext b, mtext i"))

		eval("document.querySelectorAll('circle')[2].dispatchEvent(new MouseEvent('click', { bubbles: true }))")
		frame()
		assertEquals("Radius: 5", text("#dot"))
		/** The rest prop of a component takes the attributes and the events of an SVG element. */
		assertEquals("crimson", string("document.querySelector('.mark').getAttribute('fill')"))
		eval("document.querySelector('.mark').dispatchEvent(new MouseEvent('click', { bubbles: true }))")
		frame()
		assertEquals("2", text("foreignObject p"))
		assertEquals("html,html", drawn("foreignObject p, foreignObject span"))
	}
}
