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
 * one of the first composition and Compose state isn't followed, so what changes inside comes from Lithe state: values cross back through callbacks,
 * `key(value) { Lithe { } }`, which mounts a new component, or a Lithe `state` that the composable writes.
 *
 * ```kotlin
 * @Composable
 * fun Page() {
 * 	Lithe({ classes("card") }) { Counter() }
 * }
 * ```
 *
 * See [Compose](https://lithe.ayfri.com/docs/sites/compose#both-directions).
 *
 * @param attrs the attributes of the `div` that holds the component.
 * @param content the component to mount.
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
 * `<div @mount={ composeInto(it) { Chart() } }></div>`. The composition goes with the element, since `onDispose` of the block disposes it.
 *
 * It works inside a component, a `mount`, an `effect` or a `@mount` block, and throws elsewhere.
 *
 * ```html
 * <script kotlin>
 * 	import io.github.ayfri.lithe.compose.composeInto
 * </script>
 *
 * <div @mount={ composeInto(it) { widgets.Counter { Badge() } } }></div>
 * ```
 *
 * See [Compose](https://lithe.ayfri.com/docs/sites/compose#both-directions).
 *
 * @param element the element the composition renders into.
 * @param content the composable content.
 */
fun composeInto(element: Element, content: @Composable DOMScope<org.w3c.dom.Element>.() -> Unit) {
	val composition = renderComposable(element.unsafeCast<org.w3c.dom.Element>(), content = content)
	onDispose { composition.dispose() }
}
