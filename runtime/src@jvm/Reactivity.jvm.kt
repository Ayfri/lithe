package io.github.ayfri.lithe

private val contexts = ThreadLocal.withInitial(::ReactiveContext)

internal actual val reactive: ReactiveContext get() = contexts.get()

/** Static rendering runs no effect, so nothing waits for a flush. */
internal actual fun scheduleFlush() {}

internal actual fun inCreationOrder(effects: ArrayList<Effect>): List<Effect> = effects.sortedBy { it.id }
