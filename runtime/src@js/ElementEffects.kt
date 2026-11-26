package io.github.ayfri.lithe

import web.dom.Element

/**
 * `@this={variable}`: [assign] gets the element at once, so it is set before any `mount` or `effect` of the same render runs, and gets `null` when the
 * element leaves the page.
 */
fun <T : Element> ElementScope.thisRef(assign: (T?) -> Unit) {
	assign(element.unsafeCast<T>())
	onDispose { assign(null) }
}

/** `@this={ element -> }`: [block] runs once the element is in the page, a lambda it returns runs when the element leaves. */
fun <T : Element> ElementScope.setup(block: (T) -> Any?) {
	val target = element.unsafeCast<T>()
	afterRender { block(target) }
}
