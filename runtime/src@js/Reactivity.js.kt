package io.github.ayfri.lithe

private external fun queueMicrotask(callback: () -> Unit)

/** Eager, so no reader checks that the file is initialized, and the client needs none of the errors that check throws. */
@OptIn(ExperimentalStdlibApi::class)
@EagerInitialization
internal actual val reactive = ReactiveContext()

private external object performance {
	fun now(): Double
}

/** When the update running in its microtask started, on the clock of `Event.timeStamp`, 0 outside of one: see [addListener]. */
internal var updating = 0.0

/** A microtask runs before the next paint, so the writes of one handler show in the same frame. */
internal actual fun scheduleFlush() = queueMicrotask {
	updating = performance.now()
	flush()
	updating = 0.0
}

internal actual fun failure(message: String): Throwable = js("new Error(message)").unsafeCast<Throwable>()

/** A native array sort. */
internal actual fun sortByCreation(effects: Pile<Effect>) {
	effects.items.asDynamic().sort { first: Effect, second: Effect -> first.id - second.id }
}
