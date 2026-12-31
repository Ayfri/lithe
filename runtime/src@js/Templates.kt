package io.github.ayfri.lithe

import web.dom.Element
import web.dom.Node
import web.dom.Text as DomText

/**
 * One element built by cloning [html], which holds its tags and what never changes in it, and [wire] gives it the rest. Cloning builds a whole subtree in
 * one call, so the compiler writes the rows of a `@for` this way in the browser, when they are made of elements and texts.
 */
context(ui: Ui)
fun ClonedElement(html: String, wire: TemplateNode.() -> Unit) = ui.unsafeCast<DomUi>().clone(html, wire)

/** An element of a [ClonedElement], [created] is false for one adopted from the server HTML. Children are counted as the template holds them. */
class TemplateNode internal constructor(private val element: Element, private val created: Boolean) {
	/** The attributes and listeners the template doesn't hold. */
	fun bindings(attrs: ElementScope.() -> Unit) = DomElementScope(element, element.localName, created).attrs()

	fun childAt(index: Int, wire: TemplateNode.() -> Unit) = TemplateNode(child(index).unsafeCast<Element>(), created).wire()

	fun textAt(index: Int, value: String) {
		val node = child(index).unsafeCast<DomText>()
		if (node.data != value) node.data = value
	}

	fun textAt(index: Int, value: () -> String) {
		val node = child(index).unsafeCast<DomText>()
		/** The last written value, so an update doesn't read the DOM. A clone holds a placeholder, which no read is worth. */
		var written: String? = if (created) null else node.data
		Effect {
			val current = value()
			if (current != written) node.data = current
			written = current
		}
	}

	/** Walked sibling by sibling: building the `childNodes` list of every element of a row takes a sixth of the time of creating it. */
	private fun child(index: Int): Node {
		var node = element.firstChild.known()
		repeat(index) { node = node.nextSibling.known() }
		return node
	}
}
