package io.github.ayfri.lithe.compose

import androidx.compose.runtime.Composable
import io.github.ayfri.lithe.Ui
import io.github.ayfri.lithe.hydrate
import io.github.ayfri.lithe.onDispose
import org.jetbrains.compose.web.attributes.AttrsScope
import org.jetbrains.compose.web.dom.DOMScope
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.renderComposable
import org.w3c.dom.HTMLDivElement
import web.dom.Element

/**
 * A Lithe component inside a composition, in a `div` of its own: `Lithe { Counter() }`. It mounts with the `div` and is disposed with it. [content] is the
 * one of the first composition and Compose state isn't followed, so what changes inside comes from Lithe state.
 */
@Composable
fun Lithe(attrs: (AttrsScope<HTMLDivElement>.() -> Unit)? = null, content: context(Ui) () -> Unit) {
	Div({
		attrs?.invoke(this)
		ref { host ->
			val hydration = hydrate(host.unsafeCast<Element>(), content)
			onDispose { hydration.dispose() }
		}
	})
}

/**
 * Composes [content] into [element] until the Lithe block that calls it is disposed, which is where it must be called:
 * `<div @mount={ composeInto(it) { Chart() } }></div>`.
 */
fun composeInto(element: Element, content: @Composable DOMScope<org.w3c.dom.Element>.() -> Unit) {
	val composition = renderComposable(element.unsafeCast<org.w3c.dom.Element>(), content = content)
	onDispose { composition.dispose() }
}
