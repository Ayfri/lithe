package io.github.ayfri.lithe

import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import web.components.HTMLTemplateElement
import web.dom.Element
import web.dom.Node
import web.dom.document
import web.html.HtmlSource
import web.dom.Comment as DomComment
import web.dom.Text as DomText

/** Reports an error like an uncaught one, without stopping what runs. */
private external fun reportError(error: Throwable)

/**
 * Builds the DOM. While hydrating, it adopts the server's nodes in document order instead of creating them: [next] is the next node to claim in the
 * current parent, and after hydration the node new ones are inserted before. A range of nodes that can change, a branch or a list item, sits between two
 * empty text nodes that stay in place.
 */
internal class DomUi(root: Element) : Ui() {
	private var hydrating = true
	private var replacing = false
	/** An empty root is rendered from scratch, so nothing of the page was written for it. */
	private val serverRendered = root.firstChild != null
	private var parent: Node = root
	private var next: Node? = root.firstChild

	override fun element(tag: String, attrs: ElementScope.() -> Unit, content: () -> Unit) {
		val adopted = adopt(tag)
		val element = adopted ?: document.createElement(tag)
		DomElementScope(element, created = adopted == null).attrs()
		inside(element, content)
		if (adopted == null) insert(element)
	}

	override fun rawElement(tag: String, attrs: ElementScope.() -> Unit, html: () -> String) {
		val adopted = adopt(tag)
		val element = adopted ?: document.createElement(tag)
		DomElementScope(element, created = adopted == null).attrs()
		/** An adopted element keeps what the server wrote until the value changes, its children are never walked. */
		var keep = adopted != null
		Effect {
			val value = html()
			if (keep) keep = false else element.innerHTML = HtmlSource(value)
		}
		if (adopted == null) insert(element)
	}

	override fun text(value: String) {
		claimText(value)
	}

	override fun text(value: () -> String) {
		var node: DomText? = null
		/** The last written value, so an update doesn't read the DOM. */
		var written = ""
		Effect {
			val current = value()
			val text = node
			if (text == null) node = claimText(current) else if (current != written) text.data = current
			written = current
		}
	}

	override fun comment(text: String) {
		val node = next
		if (hydrating && node is DomComment) next = node.nextSibling else insert(document.createComment(text))
	}

	override fun staticHtml(html: String) {
		if (hydrating) {
			removeNonElements()
			val node = next
			if (node is Element && html.startsWith(node.localName, 1) && html[1 + node.localName.length] in " >") {
				next = node.nextSibling
				return
			}
		}
		/** A template parses any context, including table rows. */
		template.innerHTML = HtmlSource(html)
		insert(template.content.firstChild!!)
	}

	override fun choose(branch: () -> Int, content: (Int) -> Unit) = rebuild(branch) { if (it >= 0) content(it) }

	override fun key(value: () -> Any?, content: () -> Unit) = rebuild(value) { content() }

	/** Builds [content] between two anchors, and again from scratch each time [value] changes. */
	private fun <T> rebuild(value: () -> T, content: (T) -> Unit) {
		val derived = Derived(value)
		val start = anchor()
		var end: DomText? = null
		Effect {
			val current = derived.value
			val render = { untracked { content(current) } }
			val tail = end
			if (tail == null) {
				render()
				end = anchor()
			} else at(tail, render)
			onDispose { removeBetween(start, end!!) }
		}
	}

	override fun <T> each(items: () -> List<T>, key: ((T) -> Any?)?, content: (() -> T) -> Unit) {
		val list = Derived(items)
		val start = anchor()
		var end: DomText? = null
		var rows = LinkedHashMap<Any?, Row<T>>()
		fun keyOf(index: Int, item: T) = if (key == null) index else key(item)
		fun create(item: T): Row<T> {
			val scope = Scope()
			val state = State(item)
			val first = anchor()
			scope.run { content { state.value } }
			return Row(scope, state, first, anchor())
		}
		onDispose {
			for (row in rows.values) row.scope.dispose()
			end?.let { removeBetween(start, it) }
		}
		Effect {
			val values = list.value
			untracked {
				val tail = end
				if (tail == null) {
					values.forEachIndexed { index, item -> check(rows.put(keyOf(index, item), create(item)) == null) { DUPLICATE_KEY } }
					end = anchor()
					return@untracked
				}
				val keys = values.mapIndexed(::keyOf)
				val kept = keys.toHashSet()
				check(kept.size == keys.size) { DUPLICATE_KEY }
				for ((rowKey, row) in rows) if (rowKey !in kept) {
					row.scope.dispose()
					removeBetween(row.first, row.last)
					row.first.remove()
					row.last.remove()
				}
				val updated = LinkedHashMap<Any?, Row<T>>()
				/** From the end, so every row only has to sit right before the one after it. */
				var before: Node = tail
				for (index in values.indices.reversed()) {
					val row = rows[keys[index]]?.also {
						it.state.value = values[index]
						if (it.last.nextSibling != before) move(it.first, it.last, before)
					} ?: run {
						lateinit var created: Row<T>
						at(before) { created = create(values[index]) }
						created
					}
					updated[keys[index]] = row
					before = row.first
				}
				rows = updated
			}
		}
	}

	override fun <T> await(load: suspend () -> T, pending: (() -> Unit)?, catch: ((() -> Throwable) -> Unit)?, content: (() -> T) -> Unit) {
		var server = if (hydrating) skipAwait() else null
		/** What shows: [SERVER] is the server's nodes, which stay until there is something to put in their place. */
		val shown = State(if (server == null) PENDING else SERVER)
		val value = State<Any?>(null)
		val failure = State<Throwable?>(null)
		var first = true
		fun start() = Effect {
			var stale = false
			onDispose { stale = true }
			if (!first && pending != null) shown.value = PENDING
			first = false
			load.startCoroutine(Continuation(EmptyCoroutineContext) { result ->
				if (!stale) result.fold({
					value.value = it
					shown.value = LOADED
				}) {
					if (catch == null) reportError(it) else {
						failure.value = it
						shown.value = FAILED
					}
				}
			})
		}
		/** Over a server range, loading starts once hydration is done, so even an immediate value finds the page adopted. */
		if (server == null) start() else afterRender { start() }
		rebuild({ shown.value }) { state ->
			if (state == SERVER) return@rebuild
			val replaced = server
			server = null
			replaced?.forEach { it.parentNode?.removeChild(it) }
			replacing = replaced != null
			try {
				when (state) {
					PENDING -> pending?.invoke()
					LOADED -> content { value.value.unsafeCast<T>() }
					else -> catch!! { failure.value!! }
				}
			} finally {
				replacing = false
			}
		}
	}

	/** The `@head` blocks built in place of server nodes take over the server's head elements, as the ones built while hydrating do. */
	override fun head(content: context(Ui) () -> Unit) = content(DocumentHead.block { (hydrating || replacing) && serverRendered })

	/** Moves past the nodes the server wrote for an `@await`, from its `[` comment to the matching `]`, and gives them. */
	private fun skipAwait(): List<Node>? {
		var node = next
		if (node !is DomComment || node.data != "[") return null
		val nodes = ArrayList<Node>()
		var depth = 0
		do {
			val current = node ?: break
			if (current is DomComment) {
				if (current.data == "[") depth++ else if (current.data == "]") depth--
			}
			nodes.add(current)
			node = current.nextSibling
		} while (depth > 0)
		next = node
		return nodes
	}

	/** Removes what hydration did not claim, then stops adopting. */
	fun finishHydration() {
		removeRest()
		hydrating = false
		next = null
	}

	private fun adopt(tag: String): Element? {
		if (!hydrating) return null
		removeNonElements()
		val node = next
		if (node !is Element || node.localName != tag) return null
		next = node.nextSibling
		return node
	}

	private fun claimText(value: String): DomText {
		val node = next
		if (hydrating && node is DomText && value.isNotEmpty()) {
			/** The parser merges adjacent text nodes, so the head is split off and the remainder stays for the next claim. */
			if (node.data.length > value.length && node.data.startsWith(value)) node.splitText(value.length)
			if (node.data != value) node.data = value
			next = node.nextSibling
			return node
		}
		return document.createTextNode(value).also(::insert)
	}

	private fun anchor() = document.createTextNode("").also(::insert)

	private fun insert(node: Node) {
		parent.insertBefore(node, next)
	}

	/** Builds the children of [element], and while hydrating removes the server children nothing claimed. */
	private inline fun inside(element: Element, content: () -> Unit) {
		val outerParent = parent
		val outerNext = next
		parent = element
		next = if (hydrating) element.firstChild else null
		content()
		if (hydrating) removeRest()
		parent = outerParent
		next = outerNext
	}

	/** Runs [content] later, creating nodes before [anchor]. */
	private inline fun at(anchor: Node, content: () -> Unit) {
		val outerHydrating = hydrating
		val outerParent = parent
		val outerNext = next
		hydrating = false
		parent = anchor.parentNode!!
		next = anchor
		try {
			content()
		} finally {
			hydrating = outerHydrating
			parent = outerParent
			next = outerNext
		}
	}

	private fun removeNonElements() {
		var node = next
		while (node != null && node !is Element) {
			val following = node.nextSibling
			parent.removeChild(node)
			node = following
		}
		next = node
	}

	private fun removeRest() {
		var node = next
		while (node != null) {
			val following = node.nextSibling
			parent.removeChild(node)
			node = following
		}
		next = null
	}

	private fun removeBetween(start: Node, end: Node) {
		var node = start.nextSibling
		while (node != null && node != end) {
			val following = node.nextSibling
			node.parentNode?.removeChild(node)
			node = following
		}
	}

	private fun move(first: Node, last: Node, before: Node) {
		val target = before.parentNode!!
		var node = first
		while (true) {
			val following = node.nextSibling
			target.insertBefore(node, before)
			if (node == last) return
			node = following!!
		}
	}

	private class Row<T>(val scope: Scope, val state: State<T>, val first: DomText, val last: DomText)

	private companion object {
		const val DUPLICATE_KEY = "Two items of a `@for` have the same key."
		const val SERVER = 0
		const val PENDING = 1
		const val LOADED = 2
		const val FAILED = 3
		val template by lazy { document.createElement("template").unsafeCast<HTMLTemplateElement>() }
	}
}
