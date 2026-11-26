package io.github.ayfri.lithe

import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.Updater
import androidx.compose.runtime.cache
import web.dom.Element

/**
 * `@this={variable}`: [assign] gets the element while the changes are applied, so it is set before any `mount` or `effect` of the same composition runs,
 * and gets `null` when the element leaves the page.
 */
fun <T : Element> ElementScope.thisRef(assign: (T?) -> Unit) {
	val holder = composer.cache(false) { ElementRef<T>() }
	holder.assign = assign
	Updater<Element>(composer).set(Unit) { holder.assign(unsafeCast<T>()) }
}

private class ElementRef<T : Element> : RememberObserver {
	var assign: (T?) -> Unit = {}

	override fun onRemembered() {}

	override fun onForgotten() = assign(null)

	override fun onAbandoned() {}
}

/** `@this={ element -> }`: [block] runs once the element is in the page, a lambda it returns runs when the element leaves. */
fun <T : Element> ElementScope.setup(block: (T) -> Any?) {
	val holder = composer.cache(false) { ElementSetup(block) }
	Updater<Element>(composer).set(Unit) { holder.element = unsafeCast<T>() }
}

private class ElementSetup<T : Element>(private val block: (T) -> Any?) : RememberObserver {
	var element: T? = null
	private var cleanup: Any? = null

	override fun onRemembered() {
		cleanup = block(element!!)
	}

	override fun onForgotten() = runCleanup(cleanup)

	override fun onAbandoned() {}
}

/** The cleanup rule of `mount`, `effect` and `@this`: a lambda without parameters returned by the block. */
internal fun runCleanup(result: Any?) {
	(result as? Function0<*>)?.invoke()
}
