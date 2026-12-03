package io.github.ayfri.lithe

import js.collections.JsMap

internal actual fun <V : Any> keyMap(): KeyMap<V> = HashCodeMap()

/** A JS `Map` by `hashCode`, the keys that share one are chained. */
private class HashCodeMap<V : Any> : KeyMap<V> {
	private class Entry<V>(val key: Any?, val value: V, var next: Entry<V>?)

	private val chains = JsMap<Int, Entry<V>>()

	override fun get(key: Any?): V? {
		var entry = chains.get(key.hashCode())
		while (entry != null && entry.key != key) entry = entry.next
		return entry?.value
	}

	override fun add(key: Any?, value: V) {
		val hash = key.hashCode()
		chains.set(hash, Entry(key, value, chains.get(hash)))
	}

	override fun remove(key: Any?) {
		val hash = key.hashCode()
		var previous: Entry<V>? = null
		var entry = chains.get(hash) ?: return
		while (entry.key != key) {
			previous = entry
			entry = entry.next ?: return
		}
		val next = entry.next
		when {
			previous != null -> previous.next = next
			next != null -> chains.set(hash, next)
			else -> chains.delete(hash)
		}
	}
}
