package io.github.ayfri.lithe

/**
 * The list a `@for` shows, from what a Kotlin `for` loop accepts. It is a copy, so a collection changed in place still differs from the last list.
 * Overloads, not a builder: inferring the item type through `buildList` crashes the compiler 2.4.21 when the key destructures it.
 */
fun <T> loopItems(items: Iterable<T>): List<T> = items.toList()

fun <K, V> loopItems(items: Map<K, V>): List<Map.Entry<K, V>> = items.entries.toList()

fun <T> loopItems(items: Array<T>): List<T> = items.toList()

fun <T> loopItems(items: Sequence<T>): List<T> = items.toList()

fun loopItems(items: CharSequence): List<Char> = items.toList()

fun loopItems(items: IntArray): List<Int> = items.toList()

fun loopItems(items: LongArray): List<Long> = items.toList()

fun loopItems(items: DoubleArray): List<Double> = items.toList()
