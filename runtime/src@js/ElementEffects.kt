package io.github.ayfri.lithe

import web.dom.Element

/**
 * `@ref={variable}`: [assign] gets the element at once, so it is set before any `mount` or `effect` of the same render runs, and gets `null` when the
 * element leaves the page, unless [current] shows that the variable holds another element by then, which shares it.
 */
fun <T : Element> ElementScope.thisRef(current: () -> Any? = { element }, assign: (T?) -> Unit) {
	assign(element.unsafeCast<T>())
	onDispose { if (current() === element) assign(null) }
}

/** `@mount={ }`: [block] runs once the element is in the page, [onDispose] registers what runs when the element leaves. */
fun <T : Element> ElementScope.setup(block: (T) -> Unit) {
	val target = element.unsafeCast<T>()
	afterRender { block(target) }
}
