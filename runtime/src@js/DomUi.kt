package io.github.ayfri.lithe

import io.github.ayfri.lithe.dom.Moves
import js.collections.JsMap
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import web.components.HTMLTemplateElement
import web.dom.ChildNode
import web.dom.Element
import web.dom.Node
import web.dom.document
import web.html.HtmlSource
import web.dom.Comment as DomComment
import web.dom.Text as DomText

/** Reports an error like an uncaught one, without stopping what runs. */
private external fun reportError(error: Throwable)

/** The native method: the `String` functions of the Kotlin library, `startsWith` and `substring` included, add 2 KB to the minified client of `markup`. */
internal fun String.jsStartsWith(prefix: String, position: Int): Boolean = asDynamic().startsWith(prefix, position).unsafeCast<Boolean>()

/**
 * What [DomUi] shares between its instances is at the top level, not in a companion object: Kotlin/JS keeps every constant of a companion as a field of the
 * object, and guards it with a static initializer that every client would hold.
 */
private const val SERVER = 0
private const val PENDING = 1
private const val LOADED = 2
private const val FAILED = 3
private const val HTML = "http://www.w3.org/1999/xhtml"
private const val SVG = "http://www.w3.org/2000/svg"
private const val MATHML = "http://www.w3.org/1998/Math/MathML"

/** The comment the server writes before the markup an island is given, `/lithe-slot` after it. */
private const val SLOT = "lithe-slot"

/** The ids [DomUi.uniqueId] gave, for every root of the page. An object, since a top-level variable would stay in every client. */
private object UniqueIds {
	var hydrated = 0
	var created = 0
}

/** Not `by lazy`, which brings Kotlin's property references into a client that has no other. */
@OptIn(ExperimentalStdlibApi::class)
@EagerInitialization
private val template = document.createElement("template").unsafeCast<HTMLTemplateElement>()

/** The node of each static chunk parsed so far: cloning it is cheaper than parsing it again, and a list uses a chunk once per row. */
@OptIn(ExperimentalStdlibApi::class)
@EagerInitialization
private val chunks = JsMap<String, Node>()

/** A template parses any context, including table rows. */
private fun parsed(html: String): Node = chunks.get(html) ?: run {
	template.innerHTML = HtmlSource(html)
	template.content.firstChild.known().also { chunks.set(html, it) }
}

/** The nodes from [first] to [last] included, set by [DomUi.range]. */
internal open class NodeRange {
	/** Not `lateinit`, whose check brings `UninitializedPropertyAccessException` into the client. */
	var first: Node = null.unsafeCast<Node>()
	var last: Node = null.unsafeCast<Node>()
}

/** Hydrates the children of [root]. Factories, since a second constructor makes Kotlin/JS build the class through static functions. */
internal fun DomUi(root: Element) = DomUi(root, root.firstChild, null)

/** Hydrates the siblings between [start] and [end], the comments that mark an island: nothing outside them is read or removed. */
internal fun DomUi(start: Node, end: Node) = DomUi(start.parentNode.known(), start.nextSibling, end)

/**
 * Builds the DOM. While hydrating, it adopts the server's nodes in document order instead of creating them: [next] is the next node to claim in the
 * current parent, and after hydration the node new ones are inserted before. A branch or a list, whose nodes can change, sits between two empty text
 * nodes that stay in place. Hydration stops before [end]: the comment that ends an island, or the `]` of a `@try` while its content hydrates.
 */
internal class DomUi(private var parent: Node, first: Node?, private var end: Node?) : Ui() {
	private var hydrating = true
	private var replacing = false
	/** An empty root is rendered from scratch, so nothing of the page was written for it. An island always was, even when it holds no node. */
	private val serverRendered = end != null || first != null
	private var next: Node? = first

	override fun element(tag: String, attrs: ElementScope.() -> Unit, content: () -> Unit) {
		val adopted = adopt(tag)
		val element = adopted ?: create(tag)
		DomElementScope(element, tag, created = adopted == null).attrs()
		inside(element, content)
		if (adopted == null) insert(element)
	}

	override fun rawElement(tag: String, attrs: ElementScope.() -> Unit, html: () -> String) {
		val adopted = adopt(tag)
		val element = adopted ?: create(tag)
		DomElementScope(element, tag, created = adopted == null).attrs()
		/** An adopted element keeps what the server wrote, which stands for the first value, its children are never walked. */
		var kept = adopted != null
		/** What the element holds. Writing it again would reload its frames and media, and lose the focus. */
		var written: String? = null
		Effect {
			/** Cleared before the run: an adopted element whose first value fails takes the next one. */
			val adopting = kept
			kept = false
			val value = html()
			if (!adopting && value != written) element.innerHTML = HtmlSource(value)
			written = value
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
			val text = node
			/** A first value that fails takes its place in the page all the same, where a later run writes it. */
			val current = if (text != null) value() else try {
				value()
			} catch (failure: Throwable) {
				node = claimText("")
				throw failure
			}
			if (text == null) node = claimText(current) else if (current != written) text.data = current
			written = current
		}
	}

	override fun comment(text: String) {
		val node = next
		if (hydrating && node is DomComment && node !== end) next = node.nextSibling else insert(document.createComment(text))
	}

	override fun staticHtml(html: String) {
		if (hydrating) {
			removeNonElements()
			val node = next
			if (node is Element && startsWithTag(html, node.localName)) {
				next = node.nextSibling
				return
			}
		}
		insert(document.importNode(chunk(html), true))
	}

	/** The parsed node of [html] for the current parent: the parser only gives it the namespace of SVG or MathML inside their root. */
	private fun chunk(html: String): Node {
		val namespace = foreignNamespace() ?: return parsed(html)
		val root = if (namespace == SVG) "svg" else "math"
		return parsed("<$root>$html</$root>").firstChild.known()
	}

	/** See [ClonedElement]: while hydrating, the server element is brought to the shape of the template, which [wire] then counts on. */
	fun clone(html: String, wire: TemplateNode.() -> Unit) {
		val model = chunk(html).unsafeCast<Element>()
		val found = adopt(model.localName)
		/** A server element that misses an element of the template leaves its place to a clone, which gets every attribute. */
		val adopted = found?.takeIf { conform(it, model) }
		if (adopted == null) found?.remove()
		val element = adopted ?: document.importNode(model, true)
		TemplateNode(element, created = adopted == null).wire()
		if (adopted == null) insert(element)
	}

	/**
	 * Gives [node] the texts and comments of [model] and removes what [model] doesn't have, like the rest of hydration. False when an element is missing.
	 * A text that is a line break in [model] stands for a value, which [TemplateNode.textAt] writes, so what the server wrote stays.
	 */
	private fun conform(node: Node, model: Node): Boolean {
		var expected = model.firstChild
		var found = node.firstChild
		while (expected != null) {
			val element = expected as? Element
			while (element != null && found != null && found !is Element) {
				val following = found.nextSibling
				found.unsafeCast<ChildNode>().remove()
				found = following
			}
			if (found != null && found.nodeName == expected.nodeName) {
				if (element != null) {
					if (!conform(found, element)) return false
				} else if (expected.nodeValue != "\n" && found.nodeValue != expected.nodeValue) found.nodeValue = expected.nodeValue
				found = found.nextSibling
			} else if (element != null) return false
			else node.insertBefore(document.importNode(expected, true), found)
			expected = expected.nextSibling
		}
		removeUntil(found, null)
		return true
	}

	/** An element in the namespace of the place it goes to: the browser only draws SVG and MathML elements that are in theirs. */
	private fun create(tag: String): Element {
		val namespace = when (tag) {
			"svg" -> SVG
			"math" -> MATHML
			else -> foreignNamespace()
		} ?: return document.createElement(tag)
		return document.asDynamic().createElementNS(namespace, tag).unsafeCast<Element>()
	}

	/**
	 * The namespace of what the current parent holds when that is SVG or MathML, null when it holds HTML. `<foreignObject>` and the text elements of
	 * MathML hold HTML again, like the parser reads them.
	 */
	private fun foreignNamespace(): String? {
		val element: dynamic = parent
		val namespace = element.namespaceURI.unsafeCast<String>()
		if (namespace == HTML) return null
		return when (element.localName.unsafeCast<String>()) {
			"foreignObject", "desc", "title", "mi", "mn", "mo", "ms", "mtext" -> null
			else -> namespace
		}
	}

	/** Whether [html] starts with `<tag ` or `<tag>`. */
	/** Native string checks: reading a `Char` keeps the `Char` class of Kotlin, which brings `IllegalStateException` and its parents into the client. */
	private fun startsWithTag(html: String, tag: String) = html.jsStartsWith("$tag>", 1) || html.jsStartsWith("$tag ", 1)

	override fun choose(branch: () -> Int, content: (Int) -> Unit) = rebuild(branch) { if (it >= 0) content(it) }

	override fun key(value: () -> Any?, content: () -> Unit) = rebuild(value) { content() }

	/** Builds [content] between two anchors, and again from scratch each time [value] changes. */
	private fun <T> rebuild(value: () -> T, content: (T) -> Unit) {
		val derived = Derived(value)
		val start = anchor()
		var end: Node? = null
		Effect {
			/** Registered before the content is built, so what a run that fails built leaves with it. */
			onDispose { removeBetween(start, end.known()) }
			val tail = end
			if (tail != null) {
				val current = derived.value
				at(tail) { untracked { content(current) } }
			} else try {
				val current = derived.value
				untracked { content(current) }
			} finally {
				/** Also when the value or the content fails, so the block has its place and a later run builds there. */
				end = anchor()
			}
		}
	}

	/**
	 * The content is built between two anchors like a branch, and again from scratch each time [version] changes: by an error of an effect of it while the
	 * page updates, which gives its place to [catch], and by the function [catch] gets, which gives it back. An error while the content builds is taken at
	 * once, in the same pass. The handler is only there while the content shows, so an error of [catch] goes up to the next `@try`, not round and round.
	 */
	override fun tryBlock(content: () -> Unit, catch: (() -> Throwable, () -> Unit) -> Unit) {
		val version = State(0)
		var failure: Throwable? = null
		/** Whether [failure] came while the content hydrated. */
		var early = false
		fun again() {
			/** A `retry` kept and called once the content is back would build it again and lose its state. */
			if (failure == null) return
			failure = null
			version.value++
		}
		/** After a failure while hydrating, the server's nodes go: the fallback is built anew, and takes over the server's head elements. */
		fun fallback(error: Throwable) {
			val outerHydrating = hydrating
			val outerReplacing = replacing
			if (early) {
				hydrating = false
				replacing = true
			}
			try {
				catch({ error }) { again() }
			} finally {
				hydrating = outerHydrating
				replacing = outerReplacing
			}
		}
		rebuild({ version.value }) {
			val owner = reactive.owner
			failure?.let { error ->
				owner?.onError = null
				return@rebuild fallback(error)
			}
			owner?.onError = {
				failure = it
				early = hydrating
				version.value++
			}
			val before = lastNode()
			/** The `]` after what the server wrote here: the content adopts nothing past it, and all of it goes when the content throws. */
			val closing = if (hydrating) closingMark() else null
			val outerEnd = end
			if (closing != null) {
				next = next.known().nextSibling
				end = closing
			}
			/** Owns what the content creates, so that a content that throws takes its effects and its `<head>` elements away with it. */
			val attempt = Scope()
			owner?.adopt { attempt.dispose() }
			try {
				attempt.run(content)
				if (closing != null) {
					removeUntil(next, closing)
					next = closing.nextSibling
				}
			} catch (thrown: Throwable) {
				/** What the content built or adopted before it threw goes, the fallback takes the place. */
				attempt.dispose()
				if (closing != null) next = closing.nextSibling
				removeUntil(if (before == null) parent.firstChild else before.nextSibling, next)
				failure = thrown
				early = hydrating
				owner?.onError = null
				fallback(thrown)
			} finally {
				end = outerEnd
			}
		}
	}

	/** The node before the place where the next one goes, which what is built since stays after. */
	private fun lastNode(): Node? = if (next == null) parent.lastChild else next.known().previousSibling

	override fun <T> each(items: () -> List<T>, key: ((T) -> Any?)?, content: (() -> T) -> Unit) {
		val list = Derived(items)
		val block = EachBlock(this, anchor(), key, content)
		onDispose { block.dispose() }
		Effect {
			val values = try {
				list.value
			} catch (failure: Throwable) {
				/** A list that fails before its first rows takes its place in the page all the same, where a later run builds them. */
				if (!block.placed) untracked { block.show(emptyList()) }
				throw failure
			}
			untracked { block.show(values) }
		}
	}

	override fun <T> await(load: suspend () -> T, pending: (() -> Unit)?, catch: ((() -> Throwable) -> Unit)?, content: (() -> T) -> Unit) {
		val closing = if (hydrating) closingMark() else null
		/** The `[` of what the server wrote, whose nodes stay until there is something to put in their place. */
		var server = if (closing == null) null else next
		if (closing != null) {
			/** The server nodes go away later, so a range that starts here, like a list row, needs a first node that stays. */
			anchor()
			next = closing.nextSibling
		}
		/** What shows, [SERVER] for the server's nodes. */
		val shown = State(if (server == null) PENDING else SERVER)
		val value = State<Any?>(null)
		val failure = State<Throwable?>(null)
		var first = true
		fun start() = Effect {
			var stale = false
			/** A move of the route waits for the load, before it scrolls to its place. */
			val loaded = Moves.current?.load()
			onDispose {
				stale = true
				loaded?.invoke()
			}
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
				loaded?.invoke()
			})
		}
		/** Over a server range, loading starts once hydration is done, so even an immediate value finds the page adopted. */
		if (server == null) start() else afterRender { start() }
		rebuild({ shown.value }) { state ->
			if (state == SERVER) return@rebuild
			replacing = server != null
			server?.let { removeUntil(it, closing.known().nextSibling) }
			server = null
			try {
				when (state) {
					PENDING -> pending?.invoke()
					LOADED -> content { value.value.unsafeCast<T>() }
					else -> catch.known().invoke { failure.value.known() }
				}
			} finally {
				replacing = false
			}
		}
	}

	/** The `<head>` blocks built in place of server nodes take over the server's head elements, as the ones built while hydrating do. */
	override fun head(content: context(Ui) () -> Unit) = content(DocumentHead.block { (hydrating || replacing) && serverRendered })

	/**
	 * While hydrating, the ids come in the order the server gave them, so they are the same. The ones of anything else are spelled apart: the page may
	 * still hold a server id that no component here drew.
	 */
	override fun uniqueId() = if (hydrating && serverRendered) "_${++UniqueIds.hydrated}" else "_c${++UniqueIds.created}"

	/** When the server wrote a `[` comment at [next], for an `@await` or a `@try`, the `]` comment that ends what starts there. */
	private fun closingMark(): Node? {
		var node = next
		if (node !is DomComment || node.data != "[") return null
		var depth = 0
		while (node != null) {
			if (node is DomComment) {
				if (node.data == "[") depth++ else if (node.data == "]" && --depth == 0) return node
			}
			node = node.nextSibling
		}
		return null
	}

	/**
	 * Markup a server parent gave an island. While hydrating, the nodes between the comments the server wrote around it stay as they are, and a copy of them
	 * is kept. After, a copy of those, or of the `<template>` the server wrote when the island didn't render it, is inserted. The parent doesn't run in the
	 * browser, so it never changes.
	 */
	fun slot(slot: IslandSlot) {
		val start = next
		if (hydrating && start is DomComment && start.data == SLOT) {
			var end = start.nextSibling
			while (end != null && !(end is DomComment && end.data == "/$SLOT")) end = end.nextSibling
			if (end == null) throw failure("The markup given to an island has no end mark.")
			if (slot.nodes == null) {
				val copy = document.createDocumentFragment()
				var node = start.nextSibling
				while (node != end) {
					val copied = node.known()
					copy.appendChild(copied.cloneNode(true))
					node = copied.nextSibling
				}
				slot.nodes = copy
			}
			/** The comments stay like the ones of the island: hydration changes nothing of what the server wrote. */
			next = end.nextSibling
			return
		}
		slot.nodes?.let { insert(it.cloneNode(true)) }
	}

	/** Removes what hydration did not claim, up to the end of an island, then stops adopting. */
	fun finishHydration() {
		removeUntil(next, end)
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
			if (node.data.length > value.length && node.data.jsStartsWith(value, 0)) node.splitText(value.length)
			if (node.data != value) node.data = value
			next = node.nextSibling
			return node
		}
		return document.createTextNode(value).also(::insert)
	}

	fun anchor(): Node = document.createTextNode("").also(::insert)

	private fun insert(node: Node) {
		parent.insertBefore(node, next)
	}

	/** Runs [content] and sets [range] to the nodes it built, or to an anchor when it built none. A content that fails leaves the ones it built so far. */
	fun range(range: NodeRange, content: () -> Unit) {
		val before = if (next == null) parent.lastChild else next.known().previousSibling
		try {
			content()
		} finally {
			val built = if (before == null) parent.firstChild else before.nextSibling
			range.first = if (built == null || built == next) anchor() else built
			range.last = if (next == null) parent.lastChild.known() else next.known().previousSibling.known()
		}
	}

	/** Builds the children of [element], and while hydrating removes the server children nothing claimed. */
	private inline fun inside(element: Element, content: () -> Unit) {
		val outerParent = parent
		val outerNext = next
		parent = element
		next = if (hydrating) element.firstChild else null
		try {
			content()
			/** The text of a `<textarea>` whose content claimed none of it is the `value` of a spread, which a reset of its form gives back. */
			if (hydrating && (next != element.firstChild || element.localName != "textarea")) removeRest()
		} finally {
			/** Also when the content fails, so the block around it puts its end where it was building. */
			parent = outerParent
			next = outerNext
		}
	}

	/** Runs [content] later, creating nodes before [anchor]. */
	fun <T> at(anchor: Node, content: () -> T): T {
		val outerHydrating = hydrating
		val outerParent = parent
		val outerNext = next
		hydrating = false
		parent = anchor.parentNode.known()
		next = anchor
		try {
			return content()
		} finally {
			hydrating = outerHydrating
			parent = outerParent
			next = outerNext
		}
	}

	private fun removeNonElements() {
		var node = next
		while (node != null && node !== end && node !is Element) {
			val following = node.nextSibling
			node.unsafeCast<ChildNode>().remove()
			node = following
		}
		next = node
	}

	private fun removeRest() {
		removeUntil(next, null)
		next = null
	}

	fun removeBetween(start: Node, end: Node) = removeUntil(start.nextSibling, end)

	/** Removes [first] and its following siblings, up to [end] excluded. */
	private fun removeUntil(first: Node?, end: Node?) {
		var node = first
		while (node != null && node != end) {
			val following = node.nextSibling
			node.unsafeCast<ChildNode>().remove()
			node = following
		}
	}
}
