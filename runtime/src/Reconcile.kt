package io.github.ayfri.lithe

/**
 * Which entries of [positions], the old positions of the items of a list in their new order, can stay where they are while the others move around them:
 * a longest increasing subsequence, found in O(n log n). A negative entry is a new item. The result holds 1 for an item that stays and 0 for the others:
 * a `BooleanArray` adds its filling helpers to the client, an `IntArray` is a native typed array.
 */
internal fun stayingItems(positions: IntArray): IntArray {
	/** `ends[n]` is the entry that ends the increasing subsequence of length `n + 1` with the smallest position so far. */
	val ends = IntArray(positions.size)
	val previous = IntArray(positions.size)
	var length = 0
	for (index in positions.indices) {
		val position = positions[index]
		if (position < 0) continue
		var low = 0
		var high = length
		while (low < high) {
			val middle = (low + high) ushr 1
			if (positions[ends[middle]] < position) low = middle + 1 else high = middle
		}
		previous[index] = if (low == 0) -1 else ends[low - 1]
		ends[low] = index
		if (low == length) length++
	}
	val staying = IntArray(positions.size)
	var index = if (length == 0) -1 else ends[length - 1]
	while (index >= 0) {
		staying[index] = 1
		index = previous[index]
	}
	return staying
}
