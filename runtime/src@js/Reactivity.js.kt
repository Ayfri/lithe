package io.github.ayfri.lithe

private external fun queueMicrotask(callback: () -> Unit)

/** Eager, so no reader checks that the file is initialized, and the client needs none of the errors that check throws. */
@OptIn(ExperimentalStdlibApi::class)
@EagerInitialization
internal actual val reactive = ReactiveContext()

/** True while an update runs in its microtask: see [addListener]. */
internal var updating = false

/** A microtask runs before the next paint, so the writes of one handler show in the same frame. */
internal actual fun scheduleFlush() = queueMicrotask {
	updating = true
	flush()
	updating = false
}

internal actual fun failure(message: String): Throwable = js("new Error(message)").unsafeCast<Throwable>()

/** A native array sort. */
internal actual fun sortByCreation(effects: Pile<Effect>) {
	effects.items.asDynamic().sort { first: Effect, second: Effect -> first.id - second.id }
}
