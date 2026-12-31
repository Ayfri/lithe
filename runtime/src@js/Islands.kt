package io.github.ayfri.lithe

import io.github.ayfri.lithe.dom.BrowserRoute
import js.collections.JsMap
import js.json.parse
import js.objects.Object
import js.objects.PropertyKey
import js.objects.ReadonlyRecord
import js.objects.get
import kotlinx.serialization.KSerializer
import web.components.HTMLTemplateElement
import web.dom.DocumentFragment
import web.dom.document
import web.dom.Comment as DomComment
import web.dom.Node

/** The islands a page can hydrate, by the name the server wrote in their marker. */
class IslandRegistry internal constructor() {
	internal val contents = JsMap<String, context(Ui) (IslandData) -> Unit>()

	/** [content] builds the island [name] from the props the server rendered it with. */
	fun island(name: String, content: context(Ui) (IslandData) -> Unit) {
		contents.set(name, content)
	}
}

/**
 * The props the server wrote in the marker of an island, as the JSON it parsed. Each one is an accessor, or null when the parent gave none and the
 * default of the component applies.
 */
class IslandData internal constructor(private val data: ReadonlyRecord<JsString, JsAny?>, private val templates: JsMap<String, DocumentFragment>) {
	/** Whether the parent gave the prop [name], a prop that is `null` is there all the same. */
	private fun has(name: String) = Object.hasOwn(data, name.toJsString().unsafeCast<PropertyKey>())

	/** A prop of a type JSON holds as it is, a `String`, a number or a `Boolean`, which needs no serializer, so none of them reaches the client. */
	fun <T> plain(name: String): (() -> T)? {
		if (!has(name)) return null
		val read = data[name].unsafeCast<T>()
		return { read }
	}

	fun <T> plainRequired(name: String): () -> T = plain<T>(name) ?: throw failure("The island has no prop `$name`.")

	/** A `List` of such a type, which JSON holds as an array. */
	fun <T> plainList(name: String): (() -> List<T>)? {
		if (!has(name)) return null
		val read = data[name].unsafeCast<Array<T>>().asList()
		return { read }
	}

	fun <T> plainListRequired(name: String): () -> List<T> = plainList<T>(name) ?: throw failure("The island has no prop `$name`.")

	/** A `Double` or a `Float`, which crosses as text when it is `NaN` or infinite, since JSON has no such number. */
	fun <T> number(name: String): (() -> T)? {
		if (!has(name)) return null
		val read = numberOf(data[name]).unsafeCast<T>()
		return { read }
	}

	fun <T> numberRequired(name: String): () -> T = number<T>(name) ?: throw failure("The island has no prop `$name`.")

	/** A `List` of them. */
	fun <T> numberList(name: String): (() -> List<T>)? {
		if (!has(name)) return null
		/** JavaScript's own `map`, which brings no Kotlin list class into the client. */
		val read = data[name].asDynamic().map { value: JsAny? -> numberOf(value) }.unsafeCast<Array<T>>().asList()
		return { read }
	}

	fun <T> numberListRequired(name: String): () -> List<T> = numberList<T>(name) ?: throw failure("The island has no prop `$name`.")

	/** Leaves the `null` of a nullable one, which `Number` would turn into 0. */
	private fun numberOf(value: JsAny?): JsAny? = js("typeof value === 'string' ? Number(value) : value")

	fun <T> prop(name: String, serializer: KSerializer<T>): (() -> T)? {
		if (!has(name)) return null
		val read = serializer.deserialize(IslandDecoder(data[name]))
		return { read }
	}

	fun <T> required(name: String, serializer: KSerializer<T>): () -> T = prop(name, serializer) ?: throw failure("The island has no prop `$name`.")

	/** Markup without parameters, which the page holds as HTML: rendering it takes that HTML, see [DomUi.slot]. */
	context(ui: Ui)
	fun slot(name: String): (() -> () -> Unit)? {
		if (!has(name)) return null
		val slot = IslandSlot(templates.get(name))
		val markup = { ui.unsafeCast<DomUi>().slot(slot) }
		return { markup }
	}

	context(_: Ui)
	fun slotRequired(name: String): () -> () -> Unit = slot(name) ?: throw failure("The island has no prop `$name`.")
}

/** The HTML of a markup prop of an island: the nodes the server wrote, kept untouched once adopted, or the `<template>` it wrote when it rendered none. */
internal class IslandSlot(var nodes: DocumentFragment?)

/**
 * Hydrates the islands of the page: each pair of comments `<!--lithe:name props-->` and `<!--/lithe-->` the server wrote around a component. What is
 * outside them is never read, so a page of static parts and islands ships only the code of the islands. The first failure of an island is thrown once
 * every island is up, like [hydrate] does for a page.
 */
fun hydrateIslands(register: IslandRegistry.() -> Unit) {
	val registry = IslandRegistry().apply(register)
	/** A native array, so a page of islands whose components use no list ships none. */
	val starts: Array<DomComment> = js("[]")
	collect(document.body, starts)
	var failure: Throwable? = null
	for (start in starts) {
		try {
			hydrateIsland(start, registry)
		} catch (error: Throwable) {
			if (failure == null) failure = error
		}
	}
	try {
		flush()
	} catch (error: Throwable) {
		if (failure == null) failure = error
	}
	failure?.let { throw it }
}

/**
 * [hydrateIslands] for the pages a server renders on each request, which the `main` of the Gradle plugin calls: every move loads its page there, where a
 * static site may route within an island.
 */
fun hydrateServerIslands(register: IslandRegistry.() -> Unit) {
	BrowserRoute.serverPages = true
	hydrateIslands(register)
}

private const val START = "lithe:"
private const val END = "/lithe"

/** The marks of the islands under [parent], in document order. Islands don't nest, so what is between a pair holds no other. */
private fun collect(parent: Node, starts: Array<DomComment>) {
	var node = parent.firstChild
	while (node != null) {
		if (node is DomComment && node.data.jsStartsWith(START, 0)) starts.asDynamic().push(node) else collect(node, starts)
		node = node.nextSibling
	}
}

private fun hydrateIsland(start: DomComment, registry: IslandRegistry) {
	/** JavaScript's own `indexOf` and `substring`: Kotlin's bring its character comparisons and their exceptions into a client that has no other. */
	val data = start.data.asDynamic()
	val separator = data.indexOf(" ").unsafeCast<Int>()
	val name = data.substring(START.length, separator).unsafeCast<String>()
	val content = registry.contents.get(name) ?: throw failure("The page holds the island `$name`, which the client doesn't know.")
	var end = start.nextSibling
	while (end != null && !(end is DomComment && end.data == END)) end = end.nextSibling
	if (end == null) throw failure("The island `$name` has no end mark.")
	/** The markup the island didn't render on the server follows its end mark, in templates that stay there, inert. */
	val templates = JsMap<String, DocumentFragment>()
	var following = end.nextSibling
	while (following is HTMLTemplateElement) {
		templates.set(following.getAttribute("lithe-slot") ?: break, following.content)
		following = following.nextSibling
	}
	val props = IslandData(parse(data.substring(separator + 1).unsafeCast<String>()), templates)
	val ui = DomUi(start, end)
	building { Scope().run { content(ui, props) } }
	ui.finishHydration()
}
