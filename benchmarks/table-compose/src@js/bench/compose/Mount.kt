package bench.compose

import androidx.compose.runtime.BroadcastFrameClock
import org.jetbrains.compose.web.renderComposable
import web.dom.Element

private var frame = 0L

/**
 * Compose HTML recomposes on the next animation frame, which makes a click apply its writes 16 ms later and the benchmark time that wait instead of the
 * work. This clock hands out its frame in a microtask, so the composition runs as soon as the state changes, like the other pages apply theirs.
 */
private val clock: BroadcastFrameClock = BroadcastFrameClock { js("queueMicrotask")({ clock.sendFrame(++frame) }) }

/** Composes [Table] into [element]. */
fun mount(element: Element) {
	renderComposable(element.unsafeCast<org.w3c.dom.Element>(), clock) { Table() }
}
