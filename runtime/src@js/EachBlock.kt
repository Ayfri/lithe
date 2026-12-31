package io.github.ayfri.lithe

import web.dom.ChildNode
import web.dom.Element
import web.dom.Node

/**
 * `moveBefore` keeps what a node holds while it moves, its focus, selection, animations or a loading `<iframe>`, which `insertBefore` loses. It only
 * moves a node within the document it is in, which a row staying in its parent always does. Safari lacks it.
 */
@OptIn(ExperimentalStdlibApi::class)
@EagerInitialization
private val MOVE: String = if (js("'moveBefore' in Element.prototype").unsafeCast<Boolean>()) "moveBefore" else "insertBefore"

/**
 * The rows of a `@for` between [start] and its end anchor. A row is the range of nodes from its first to its last one, without anchors of its own:
 * whatever can change inside it sits between anchors that stay, so those two nodes never change. Code that replaces them, like a library that swaps an
 * element for another, breaks the list.
 */
internal class EachBlock<T>(
	private val ui: DomUi,
	private val start: Node,
	private val key: ((T) -> Any?)?,
	private val content: (() -> T) -> Unit,
) {
	/** Set by the first [show], which builds the rows where the page is being built. */
	private var end: Node? = null
	private var rows = ArrayList<Row<T>>()

	/** Whether the first [show] ran, so the block has its place in the page. */
	val placed get() = end != null

	fun show(values: List<T>) {
		val end = end
		if (end != null) return update(values, end)
		try {
			val keys = keysOf(values)
			checkUnique(keys)
			var failure: Throwable? = null
			for ((index, item) in values.withIndex()) try {
				rows.add(create(keys[index], item))
			} catch (error: Throwable) {
				failure = failure ?: error
			}
			failure?.let { throw it }
		} finally {
			/** Also when a key or a row fails, so the rows that were built are the list, which the next change updates where it is. */
			this.end = ui.anchor()
		}
	}

	fun dispose() {
		for (row in rows) row.scope.dispose()
		end?.let { ui.removeBetween(start, it) }
	}

	/** Without a key an item is identified by its position. */
	private fun keysOf(values: List<T>): List<Any?> = List(values.size) { if (key == null) it else key.invoke(values[it]) }

	private fun checkUnique(keys: List<Any?>) {
		if (key == null) return
		val seen = keyMap<Unit>()
		for (each in keys) {
			if (seen[each] != null) throw failure("Two items of a `@for` have the same key.")
			seen.add(each, Unit)
		}
	}

	private fun create(rowKey: Any?, item: T): Row<T> {
		val row = Row(rowKey, State(item))
		try {
			row.scope.run { ui.range(row) { content { row.state.value } } }
		} catch (failure: Throwable) {
			/** What a row that fails built leaves with it, so the list only holds whole rows. */
			row.scope.dispose()
			remove(row)
			throw failure
		}
		return row
	}

	/**
	 * The rows that keep their place at both ends are left alone. In between, the rows of a longest sequence that is still in order stay, and the others
	 * move or are built around them: swapping two rows moves two rows, whatever lies between them.
	 */
	private fun update(values: List<T>, end: Node) {
		if (values.isEmpty()) return clear(end)
		val old = rows
		val keys = keysOf(values)
		val shortest = minOf(old.size, keys.size)
		var head = 0
		while (head < shortest && old[head].key == keys[head]) head++
		var tail = 0
		while (head + tail < shortest && old[old.size - 1 - tail].key == keys[keys.size - 1 - tail]) tail++
		val oldEnd = old.size - tail

		/** Where each item between those ends was, or -1 for a new one. */
		val positions = IntArray(keys.size - tail - head) { -1 }
		if (positions.isNotEmpty()) {
			val before = keyMap<Int>()
			for (index in head..<oldEnd) before.add(old[index].key, index)
			for (offset in positions.indices) positions[offset] = before[keys[head + offset]] ?: -1
		}

		val kept = IntArray(oldEnd - head)
		var ordered = true
		var last = -1
		/** Each item found an old row of its own, as on a swap or a sort, so no two share a key and [checkUnique] needs no map. */
		var distinct = true
		for (position in positions) {
			if (position < 0 || kept[position - head] == 1) distinct = false
			if (position < 0) continue
			kept[position - head] = 1
			if (position < last) ordered = false
			last = position
		}
		/** Before the page changes. */
		if (!distinct) checkUnique(keys)
		/** Every row of a list goes at once, an empty list has nothing to remove. */
		if (last < 0 && head == 0 && tail == 0 && old.isNotEmpty()) clear(end)
		else for (index in head..<oldEnd) {
			if (kept[index - head] == 1) continue
			old[index].scope.dispose()
			remove(old[index])
		}

		/**
		 * From the start, so every row only has to sit right after the one before it, and new rows are built in the order of their items, which their
		 * `mount` blocks and effects then run in.
		 */
		val staying = if (ordered) null else stayingItems(positions)
		val next = ArrayList<Row<T>>(keys.size)
		for (index in 0..<head) next.add(old[index].also { it.state.value = values[index] })
		var previous = if (head > 0) old[head - 1].last else start
		var failure: Throwable? = null
		for (offset in positions.indices) {
			val position = positions[offset]
			val following = previous.nextSibling.known()
			val row = if (position >= 0) old[position].also {
				it.state.value = values[head + offset]
				/** A row that already follows can't move before its own first node. */
				if (staying != null && staying[offset] == 0 && it.first != following) move(it, following)
			} else try {
				ui.at(following) { create(keys[head + offset], values[head + offset]) }
			} catch (error: Throwable) {
				/** The list holds the other items, and builds this one again at its next change. */
				failure = failure ?: error
				continue
			}
			next.add(row)
			previous = row.last
		}

		for (index in oldEnd..<old.size) next.add(old[index].also { it.state.value = values[index - old.size + values.size] })
		rows = next
		failure?.let { throw it }
	}

	/** Removes every row, in one write when they are all their parent holds. */
	private fun clear(end: Node) {
		for (row in rows) row.scope.dispose()
		if (start.previousSibling == null && end.nextSibling == null) start.parentNode.unsafeCast<Element>().replaceChildren(start, end)
		else ui.removeBetween(start, end)
		rows = ArrayList()
	}

	private fun remove(row: Row<T>) = forEachNode(row) { it.unsafeCast<ChildNode>().remove() }

	private fun move(row: Row<T>, before: Node) {
		val parent = before.parentNode.asDynamic()
		forEachNode(row) { parent[MOVE](it, before) }
	}

	/** Calls [block] with each node of [row], which may take it elsewhere. */
	private inline fun forEachNode(row: Row<T>, block: (Node) -> Unit) {
		var node = row.first
		while (node != row.last) {
			val following = node.nextSibling.known()
			block(node)
			node = following
		}
		block(node)
	}

	private class Row<T>(val key: Any?, val state: State<T>) : NodeRange() {
		val scope = Scope()
	}
}
