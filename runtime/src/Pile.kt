package io.github.ayfri.lithe

/**
 * A list that only grows, read by index, for the queues of the reactivity: an `ArrayList` brings its parent classes, its iterators and the exceptions
 * they throw into a client whose app has no list of its own, about 950 bytes with Brotli. The browser's array grows natively.
 */
internal class Pile<T> {
	var items = arrayOf<Any?>()
		private set
	var size = 0
		private set

	fun add(item: T) {
		items = append(items, size++, item)
	}

	@Suppress("UNCHECKED_CAST")
	operator fun get(index: Int): T = items[index] as T

	fun isNotEmpty() = size > 0

	inline fun forEach(action: (T) -> Unit) {
		for (index in 0..<size) action(get(index))
	}
}

/** [items] with [item] at [index], their size: the same array grown natively in the browser, a larger copy when it is full on the JVM. */
internal expect fun append(items: Array<Any?>, index: Int, item: Any?): Array<Any?>
