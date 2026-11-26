package io.github.ayfri.lithe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ComposeNode
import androidx.compose.runtime.Updater
import androidx.compose.runtime.currentComposer
import web.dom.Element
import web.dom.Node
import web.dom.Text as DomText

actual fun ElementScope.attr(name: String, value: String?) = Updater<Element>(composer).set(value) { setOrRemove(name, it) }

actual fun ElementScope.attributes(values: Map<String, String?>) = Updater<Element>(composer).set(values) { next ->
	/** The names written last time are kept on the element, so the ones that left the map can be removed. */
	val previous = asDynamic().litheAttributes.unsafeCast<Map<String, String?>?>()
	previous?.keys?.forEach { if (it !in next) removeAttribute(it) }
	for ((name, value) in next) setOrRemove(name, value)
	asDynamic().litheAttributes = next
}

private fun Element.setOrRemove(name: String, value: String?) {
	if (value == null) removeAttribute(name) else if (getAttribute(name) != value) setAttribute(name, value)
	/** The `value` and `checked` attributes are only defaults once the user touched a control, so the property follows them. */
	if (localName == "input") when (name) {
		"value" -> if (asDynamic().type != "file" && asDynamic().value != value.orEmpty()) asDynamic().value = value.orEmpty()
		"checked" -> asDynamic().checked = value != null
	}
}

/** One property write: reassigning replaces the handler, where `addEventListener` would need a removal on every recomposition because lambdas get new identities. */
actual fun ElementScope.on(type: String, listener: () -> Unit) = Updater<Element>(composer).set(listener) {
	asDynamic()["on$type"] = it
}

@Composable
actual fun Element(tag: String, attrs: ElementScope.() -> Unit, content: @Composable () -> Unit) {
	val composer = currentComposer
	val applier = composer.applier as DomApplier
	val scope = ElementScope(composer)
	ComposeNode<Element, DomApplier>({ applier.claimElement(tag) }, { scope.attrs() }, content)
}

@Composable
actual fun RawElement(tag: String, attrs: ElementScope.() -> Unit, html: String) {
	val composer = currentComposer
	val applier = composer.applier as DomApplier
	val scope = ElementScope(composer)
	/** The first content is written by the factory unless the server already did, `update` skips the initial composition. */
	ComposeNode<Element, DomApplier>({ applier.claimRaw(tag, html) }, {
		scope.attrs()
		update(html) { innerHTML = it.unsafeCast<Nothing>() }
	})
}

@Composable
actual fun Text(value: String) {
	val applier = currentComposer.applier as DomApplier
	/** Hydration applies the value to adopted nodes too, an identical write would still queue a mutation record. */
	ComposeNode<DomText, DomApplier>({ applier.claimText(value) }, { set(value) { if (data != it) data = it } })
}

@Composable
actual fun Comment(text: String) {
	val applier = currentComposer.applier as DomApplier
	ComposeNode<Node, DomApplier>({ applier.claimComment(text) }, {})
}

@Composable
actual fun StaticHtml(html: String) {
	val applier = currentComposer.applier as DomApplier
	ComposeNode<Node, DomApplier>({ applier.claimStatic(html) }, {})
}
