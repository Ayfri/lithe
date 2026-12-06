package io.github.ayfri.lithe

private val contexts = ThreadLocal.withInitial(::ReactiveContext)

internal actual val reactive: ReactiveContext get() = contexts.get()

/** Static rendering runs no effect, so nothing waits for a flush. */
internal actual fun scheduleFlush() {}

internal actual fun failure(message: String): Throwable = IllegalStateException(message)

internal actual fun sortByCreation(effects: Pile<Effect>) = effects.items.sortWith(compareBy { (it as Effect).id }, 0, effects.size)

internal actual fun <V : Any> keyMap(): KeyMap<V> = object : KeyMap<V> {
	private val values = HashMap<Any?, V>()

	override fun get(key: Any?) = values[key]

	override fun add(key: Any?, value: V) {
		values[key] = value
	}

	override fun remove(key: Any?) {
		values.remove(key)
	}
}
