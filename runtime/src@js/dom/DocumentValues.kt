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

/** `val hidden by document.hidden()`: whether the page is out of sight, such as a tab in the background. Static rendering takes it as false. */
fun Document.hidden(): Signal<Boolean> = followed(false, "visibilitychange") { hidden }

/** `val focused by document.activeElement()`: the element that has the focus, in browser code only. */
fun Document.activeElement(): Signal<Element?> = followed(null, "focusin", "focusout") { activeElement }

/** `val element by document.fullscreenElement()`: the element shown full screen, in browser code only. */
fun Document.fullscreenElement(): Signal<Element?> = followed(null, "fullscreenchange") { fullscreenElement }

/** `val width by document.body.clientWidth()`: the inner width of an element, padding included. Static rendering takes it as 0. */
fun HTMLElement.clientWidth(): Signal<Int> = resized { clientWidth }

/** `val height by document.body.clientHeight()`, like [clientWidth]. */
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
