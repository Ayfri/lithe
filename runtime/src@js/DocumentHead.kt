package io.github.ayfri.lithe

import web.dom.Element
import web.dom.document

/**
 * The `<head>` of the document, which every hydrated root shares. Among the elements of the `@head` blocks that have the same key, only the winners are
 * in it (see [headWinners]), and what the page had for a key comes back once no block sets it. There is no marker in the HTML: while hydrating, the
 * server elements of a key are replaced, and an element without a key takes over the server one that equals it, so a script doesn't run twice.
 */
internal object DocumentHead {
	private var blocks = 0
	private val slots = HashMap<String, Slot>()

	/** The elements without a key that a block took over from the server HTML. */
	private val adopted = HashSet<Element>()

	private class Entry(val block: Int, val element: Element)

	/** The elements of one key: those of the blocks, and the [original] ones of the page. */
	private class Slot(val original: List<Element>) {
		val entries = ArrayList<Entry>()
	}

	/** Where one block builds its elements, [hydrating] is true while the server rendered what is being built. */
	fun block(hydrating: () -> Boolean): Ui = BlockUi(blocks++, hydrating)

	private fun elements() = document.head.querySelectorAll(":scope > *").let { nodes -> List(nodes.length) { nodes[it] as Element } }

	/** Puts [element] in the head, and returns what takes it out. */
	private fun add(block: Int, element: Element, hydrating: Boolean): () -> Unit {
		val key = headKey(element.localName, element::getAttribute)
		if (key == null) {
			val server = if (hydrating) elements().firstOrNull { it !in adopted && it.isEqualNode(element) } else null
			val node = server?.also(adopted::add) ?: element.also { document.head.appendChild(it) }
			return {
				adopted.remove(node)
				node.remove()
			}
		}
		val slot = slots.getOrPut(key) {
			val found = elements().filter { headKey(it.localName, it::getAttribute) == key }
			/** While hydrating these were written for a block. Later they come from the template, which keeps them for when no block sets the key. */
			if (hydrating) found.forEach { it.remove() }
			Slot(if (hydrating) emptyList() else found)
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
	private class BlockUi(private val block: Int, private val hydrating: () -> Boolean) : Ui() {
		/** The element being built, which receives its text. */
		private lateinit var current: Element

		override fun element(tag: String, attrs: ElementScope.() -> Unit, content: () -> Unit) = build(tag, attrs) { content() }

		override fun rawElement(tag: String, attrs: ElementScope.() -> Unit, html: () -> String) = build(tag, attrs) { text(html) }

		private inline fun build(tag: String, noinline attrs: ElementScope.() -> Unit, content: () -> Unit) {
			current = document.createElement(tag)
			val element = current
			DomElementScope(element, created = true).attrs()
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

		override fun comment(text: String) {}

		override fun staticHtml(html: String) = error("`@head` takes elements, not `StaticHtml`, which has no key.")

		override fun choose(branch: () -> Int, content: (Int) -> Unit) {
			val index = Derived(branch)
			Effect {
				val current = index.value
				if (current >= 0) untracked { content(current) }
			}
		}

		override fun key(value: () -> Any?, content: () -> Unit) = error("`@head` takes no `Key`, its elements follow the state on their own.")

		override fun <T> each(items: () -> List<T>, key: ((T) -> Any?)?, content: (() -> T) -> Unit) {
			val list = Derived(items)
			Effect {
				val values = list.value
				untracked { for (item in values) content { item } }
			}
		}

		override fun <T> await(load: suspend () -> T, pending: (() -> Unit)?, catch: ((() -> Throwable) -> Unit)?, content: (() -> T) -> Unit) =
			error("`@head` takes no `Await`, put the `@head` in a component inside it.")

		override fun head(content: context(Ui) () -> Unit) = error("`Head` can't be inside another one.")
	}
}
