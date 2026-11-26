package io.github.ayfri.lithe

private external fun queueMicrotask(callback: () -> Unit)

internal actual val reactive = ReactiveContext()

/** A microtask runs before the next paint, so the writes of one handler show in the same frame. */
internal actual fun scheduleFlush() = queueMicrotask(::flush)
