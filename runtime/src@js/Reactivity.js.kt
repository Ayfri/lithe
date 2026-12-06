package io.github.ayfri.lithe

private external fun queueMicrotask(callback: () -> Unit)

internal actual val reactive = ReactiveContext()

/** A microtask runs before the next paint, so the writes of one handler show in the same frame. */
internal actual fun scheduleFlush() = queueMicrotask { flush() }

internal actual fun failure(message: String): Throwable = js("new Error(message)").unsafeCast<Throwable>()

/** A native array sort. */
internal actual fun sortByCreation(effects: Pile<Effect>) {
	effects.items.asDynamic().sort { first: Effect, second: Effect -> first.id - second.id }
}
