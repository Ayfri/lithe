package io.github.ayfri.lithe.dom

import io.github.ayfri.lithe.Signal
import io.github.ayfri.lithe.State
import io.github.ayfri.lithe.onDispose
import io.github.ayfri.lithe.state
import web.dom.Document
import web.dom.Element
import web.html.HTMLElement
import web.resize.ResizeObserver
import web.resize.ResizeObserverBoxOptions
import web.resize.ResizeObserverOptions
import web.resize.borderBox

/**
 * `val hidden by document.hidden()`: whether the page is out of sight, such as a tab in the background, which the component follows. Static rendering takes
 * it as false.
 *
 * Like every page value, it works in the script of a component, `mount`, `effect` and `@mount`, and throws elsewhere.
 *
 * ```html
 * <script kotlin>
 * 	import web.dom.document
 *
 * 	val hidden by document.hidden()
 * </script>
 *
 * <p>{if (hidden) "In the background" else "Visible"}</p>
 * ```
 *
 * See [Page values](https://lithe.ayfri.com/docs/components/events#page-values).
 */
fun Document.hidden(): Signal<Boolean> = followed(false, "visibilitychange") { hidden }

/**
 * `val focused by document.activeElement()`: the element that has the focus, in browser code only. The markup can't read it, because static rendering has no
 * element types, so it serves `effect` and event handlers.
 */
fun Document.activeElement(): Signal<Element?> = followed(null, "focusin", "focusout") { activeElement }

/**
 * `val element by document.fullscreenElement()`: the element shown full screen, in browser code only. The markup can't read it, because static rendering has
 * no element types, so it serves `effect` and event handlers.
 */
fun Document.fullscreenElement(): Signal<Element?> = followed(null, "fullscreenchange") { fullscreenElement }

/**
 * `val width by document.body.clientWidth()`: the inner width of an element in pixels, padding included, which the component follows as the element
 * resizes. Static rendering takes it as 0. It works on any HTML element, such as `it.clientWidth()` in `@mount`, and stops following when what called it
 * leaves the page.
 *
 * ```html
 * <script kotlin>
 * 	import web.dom.document
 *
 * 	val width by document.body.clientWidth()
 * </script>
 *
 * <p>The body is {width} px wide</p>
 * ```
 *
 * See [Page values](https://lithe.ayfri.com/docs/components/events#page-values).
 */
fun HTMLElement.clientWidth(): Signal<Int> = resized { clientWidth }

/** `val height by document.body.clientHeight()`: the inner height of an element in pixels, like [clientWidth]. */
fun HTMLElement.clientHeight(): Signal<Int> = resized { clientHeight }

private fun HTMLElement.resized(read: HTMLElement.() -> Int): State<Int> {
	val value = state(0)
	/** It also runs once when it starts observing, after the layout that follows, so static rendering and hydration agree on 0. */
	val observer = ResizeObserver { _, _ -> value.value = read() }
	/** The border box changes with the padding too, which the default content box leaves out and `clientWidth` includes. */
	observer.observe(this, ResizeObserverOptions(box = ResizeObserverBoxOptions.borderBox))
	onDispose { observer.disconnect() }
	return value
}
