package io.github.ayfri.lithe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ComposeNode
import androidx.compose.runtime.Updater
import androidx.compose.runtime.currentComposer
import org.w3c.dom.Node
import org.w3c.dom.Element as DomElement
import org.w3c.dom.Text as DomText

actual fun ElementScope.attr(name: String, value: String?) = Updater<DomElement>(composer).set(value) {
	if (it == null) removeAttribute(name) else if (getAttribute(name) != it) setAttribute(name, it)
}

/** One property write: reassigning replaces the handler, where `addEventListener` would need a removal on every recomposition because lambdas get new identities. */
actual fun ElementScope.on(type: String, listener: () -> Unit) = Updater<DomElement>(composer).set(listener) {
	asDynamic()["on$type"] = it
}

@Composable
actual fun Element(tag: String, attrs: ElementScope.() -> Unit, content: @Composable () -> Unit) {
	val composer = currentComposer
	val applier = composer.applier as DomApplier
	val scope = ElementScope(composer)
	ComposeNode<DomElement, DomApplier>({ applier.claimElement(tag) }, { scope.attrs() }, content)
}

@Composable
actual fun Text(value: String) {
	val applier = currentComposer.applier as DomApplier
	/** Hydration applies the value to adopted nodes too, an identical write would still queue a mutation record. */
	ComposeNode<DomText, DomApplier>({ applier.claimText(value) }, { set(value) { if (data != it) data = it } })
}

@Composable
actual fun StaticHtml(html: String) {
	val applier = currentComposer.applier as DomApplier
	ComposeNode<Node, DomApplier>({ applier.claimStatic(html) }, {})
}
