package io.github.ayfri.lithe

private external fun queueMicrotask(callback: () -> Unit)

internal actual val reactive = ReactiveContext()

/** A microtask runs before the next paint, so the writes of one handler show in the same frame. */
internal actual fun scheduleFlush() = queueMicrotask { flush() }

/** A native array sort, in place on a copy. */
internal actual fun inCreationOrder(effects: ArrayList<Effect>): List<Effect> {
	val sorted = effects.toTypedArray()
	sorted.asDynamic().sort { first: Effect, second: Effect -> first.id - second.id }
	return sorted.asList()
}
