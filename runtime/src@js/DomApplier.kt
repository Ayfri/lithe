package io.github.ayfri.lithe

import androidx.compose.runtime.AbstractApplier
import kotlinx.browser.document
import org.w3c.dom.HTMLTemplateElement
import org.w3c.dom.Node
import org.w3c.dom.get
import org.w3c.dom.Element as DomElement
import org.w3c.dom.Text as DomText

/**
 * Applier on raw DOM nodes. While hydrating, the node factories adopt the existing DOM children in composition order instead of creating nodes.
 *
 * Compose runs the factories of the initial composition in pre-order with [current] set to the parent, then calls `down`, then `up` after the children.
 */
internal class DomApplier(root: DomElement) : AbstractApplier<Node>(root) {
	private var hydrating = true
	private var cursor: Node? = root.firstChild
	private val cursors = ArrayList<Node?>()

	/** The last static node: its children belong to the static chunk, so hydration neither walks nor cleans them. */
	private var opaque: Node? = null

	/** A template parses any context, including table rows, and one element serves every static chunk. */
	private val template = document.createElement("template").unsafeCast<HTMLTemplateElement>()

	fun claimElement(tag: String): DomElement {
		if (hydrating) {
			removeNonElementsAtCursor()
			val node = cursor
			if (node is DomElement && node.localName == tag) {
				cursor = node.nextSibling
				return node
			}
		}
		return document.createElement(tag)
	}

	fun claimText(value: String): DomText {
		val node = cursor
		if (hydrating && node is DomText && value.isNotEmpty()) {
			/** The parser merges adjacent text nodes, so the head is split off and the remainder stays for the next claim. */
			cursor = if (node.data.length > value.length && node.data.startsWith(value)) node.splitText(value.length) else node.nextSibling
			return node
		}
		return document.createTextNode(value)
	}

	fun claimStatic(html: String): Node {
		var node: Node? = null
		if (hydrating) {
			removeNonElementsAtCursor()
			val candidate = cursor
			if (candidate is DomElement && html.startsWith(candidate.localName, 1) && html[1 + candidate.localName.length] in " >") {
				cursor = candidate.nextSibling
				node = candidate
			}
		}
		node = node ?: template.apply { innerHTML = html }.content.firstChild!!
		if (hydrating) opaque = node
		return node
	}

	fun finishHydration() {
		removeFromCursor()
		hydrating = false
		opaque = null
		cursor = null
		cursors.clear()
	}

	override fun down(node: Node) {
		super.down(node)
		if (hydrating) {
			cursors.add(cursor)
			cursor = if (node === opaque) null else node.firstChild
		}
	}

	override fun up() {
		if (hydrating) {
			removeFromCursor()
			cursor = cursors.removeAt(cursors.lastIndex)
		}
		super.up()
	}

	override fun insertTopDown(index: Int, instance: Node) {}

	/** Adopted nodes are already children of [current], the others are attached once their own subtree is built. */
	override fun insertBottomUp(index: Int, instance: Node) {
		if (instance.parentNode !== current) current.insertBefore(instance, current.childNodes[index])
	}

	override fun remove(index: Int, count: Int) {
		repeat(count) { current.removeChild(current.childNodes[index]!!) }
	}

	/** Same effect as the `MutableList.move` of [AbstractApplier], including its adjacent swap. */
	override fun move(from: Int, to: Int, count: Int) {
		val children = current.childNodes
		if (count == 1 && (from == to + 1 || from == to - 1)) {
			val a = children[from]!!
			val b = children[to]!!
			if (from < to) current.insertBefore(b, a) else current.insertBefore(a, b)
			return
		}
		val dest = if (from > to) to else to - count
		val moved = Array(count) { children[from + it]!! }
		val before = children[if (dest < from) dest else dest + count]
		for (node in moved) current.insertBefore(node, before)
	}

	override fun onClear() {
		root.textContent = ""
	}

	private fun removeNonElementsAtCursor() {
		var node = cursor
		while (node != null && node !is DomElement) {
			val next = node.nextSibling
			current.removeChild(node)
			node = next
		}
		cursor = node
	}

	private fun removeFromCursor() {
		var node = cursor
		while (node != null) {
			val next = node.nextSibling
			current.removeChild(node)
			node = next
		}
	}
}
