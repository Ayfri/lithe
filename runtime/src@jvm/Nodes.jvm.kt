package io.github.ayfri.lithe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ComposeNode
import androidx.compose.runtime.Updater
import androidx.compose.runtime.currentComposer

actual fun ElementScope.attr(name: String, value: String?) = Updater<HtmlElement>(composer).set(value) {
	if (it == null) attributes.remove(name) else attributes[name] = it
}

actual fun ElementScope.attributes(values: Map<String, String?>) = Updater<HtmlElement>(composer).set(values) { next ->
	attributes.clear()
	for ((name, value) in next) if (value != null) attributes[name] = value
}

@Suppress("UNUSED_PARAMETER")
actual fun ElementScope.on(type: String, listener: () -> Unit) {}

@Composable
actual fun Element(tag: String, attrs: ElementScope.() -> Unit, content: @Composable () -> Unit) {
	val scope = ElementScope(currentComposer)
	ComposeNode<HtmlElement, HtmlApplier>({ HtmlElement(tag) }, { scope.attrs() }, content)
}

@Composable
actual fun RawElement(tag: String, attrs: ElementScope.() -> Unit, html: String) {
	val scope = ElementScope(currentComposer)
	ComposeNode<HtmlElement, HtmlApplier>({ HtmlElement(tag) }, {
		scope.attrs()
		set(html) {
			children.clear()
			children.add(if (tag == "script" || tag == "style") HtmlText(it) else HtmlStatic(it))
		}
	})
}

@Composable
actual fun Text(value: String) {
	ComposeNode<HtmlText, HtmlApplier>({ HtmlText(value) }, { update(value) { data = it } })
}

@Composable
actual fun Comment(text: String) {
	ComposeNode<HtmlStatic, HtmlApplier>({ HtmlStatic("<!--$text-->") }, {})
}

@Composable
actual fun StaticHtml(html: String) {
	ComposeNode<HtmlStatic, HtmlApplier>({ HtmlStatic(html) }, {})
}
