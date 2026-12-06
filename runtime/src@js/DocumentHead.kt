package io.github.ayfri.lithe

import js.collections.JsMap
import js.collections.JsSet
import web.dom.Element
import web.dom.document

/**
 * The `<head>` of the document, which every hydrated root shares. Among the elements of the `<head>` blocks that have the same key, only the winners are
 * in it (see [headWinners]), and what the page had for a key comes back once no block sets it. There is no marker in the HTML: while hydrating, the
 * server element that equals the one of a block is replaced, and an element without a key takes over the server one that equals it, so a script doesn't
 * run twice.
 */
internal object DocumentHead {
	private var blocks = 0
	private val slots = JsMap<String, Slot>()

	/** The elements without a key that a block took over from the server HTML. */
	private val adopted = JsSet<Element>()

	private class Entry(val block: Int, val element: Element)

	/** The elements of one key: those of the blocks, and the [original] ones of the page. */
	private class Slot(val original: List<Element>) {
		val entries = ArrayList<Entry>()
	}

	/** Where one block builds its elements, [hydrating] is true while the server rendered what is being built. */
	fun block(hydrating: () -> Boolean): Ui = BlockUi(blocks++, hydrating)

	private fun elements() = document.head.querySelectorAll(":scope > *").let { nodes -> List(nodes.length) { nodes[it] } }

	/** Puts [element] in the head, and returns what takes it out. */
	private fun add(block: Int, element: Element, hydrating: Boolean): () -> Unit {
		val key = headKey(element.localName, element::getAttribute)
		if (key == null) {
			val server = if (hydrating) elements().firstOrNull { !adopted.has(it) && it.isEqualNode(element) } else null
			val node = server?.also { adopted.add(it) } ?: element.also { document.head.appendChild(it) }
			return {
				adopted.delete(node)
				node.remove()
			}
		}
		val slot = slots.get(key) ?: run {
			val found = elements().filter { headKey(it.localName, it::getAttribute) == key }
			/**
			 * While hydrating, the server wrote the element of this block, which goes. The others are the page's own, kept for when no block sets the key:
			 * the server takes back the `<head>` of a `@try` content that failed, so the template's title is still there.
			 */
			val written = if (hydrating) found.filter { it.isEqualNode(element) } else emptyList()
			written.forEach { it.remove() }
			Slot(found.filterNot { it in written }).also { slots.set(key, it) }
		}
		val entry = Entry(block, element)
		slot.entries.add(entry)
		show(key, slot)
		return {
			slot.entries.remove(entry)
			element.remove()
			show(key, slot)
		}
	}

	private fun show(key: String, slot: Slot) {
		val visible = if (slot.entries.isEmpty()) slot.original else headWinners(key, slot.entries) { it.block }.map { it.element }
		for (element in slot.original + slot.entries.map { it.element }) if (element !in visible) element.remove()
		for (element in visible) if (!element.isConnected) document.head.appendChild(element)
	}

	/** Builds the elements apart from the page, each one updates itself whether it is in the head or not. */
	private class BlockUi(private val block: Int, private val hydrating: () -> Boolean) : HeadUi() {
		/** The element being built, which receives its text. */
		private lateinit var current: Element

		override fun element(tag: String, attrs: ElementScope.() -> Unit, content: () -> Unit) = build(tag, attrs) { content() }

		override fun rawElement(tag: String, attrs: ElementScope.() -> Unit, html: () -> String) = build(tag, attrs) { text(html) }

		private inline fun build(tag: String, noinline attrs: ElementScope.() -> Unit, content: () -> Unit) {
			current = document.createElement(tag)
			val element = current
			DomElementScope(element, tag, created = true).attrs()
			content()
			onDispose(add(block, element, hydrating()))
		}

		override fun text(value: String) {
			current.textContent = value
		}

		override fun text(value: () -> String) {
			val element = current
			Effect { element.textContent = value() }
		}

		override fun choose(branch: () -> Int, content: (Int) -> Unit) {
			val index = Derived(branch)
			Effect {
				val current = index.value
				if (current >= 0) untracked { content(current) }
			}
		}

		override fun <T> each(items: () -> List<T>, key: ((T) -> Any?)?, content: (() -> T) -> Unit) {
			val list = Derived(items)
			Effect {
				val values = list.value
				untracked { for (item in values) content { item } }
			}
		}
	}
}
