package io.github.ayfri.lithe

import js.json.parse
import js.json.stringify
import js.objects.Object
import js.objects.PropertyKey
import js.objects.ReadonlyRecord
import js.objects.get
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import web.dom.document
import web.dom.Comment as DomComment
import web.dom.Node

/** The islands a page can hydrate, by the name the server wrote in their marker. */
class IslandRegistry internal constructor() {
	internal val contents = HashMap<String, context(Ui) (IslandData) -> Unit>()

	/** [content] builds the island [name] from the props the server rendered it with. */
	fun island(name: String, content: context(Ui) (IslandData) -> Unit) {
		contents[name] = content
	}
}

/**
 * The props the server wrote in the marker of an island, as the JSON it parsed. Each one is an accessor, or null when the parent gave none and the
 * default of the component applies.
 */
class IslandData internal constructor(private val data: ReadonlyRecord<JsString, JsAny?>) {
	/** Whether the parent gave the prop [name], a prop that is `null` is there all the same. */
	private fun has(name: String) = Object.hasOwn(data, name.toJsString().unsafeCast<PropertyKey>())

	/** A prop of a type JSON holds as it is, a `String`, a number or a `Boolean`, which needs no serializer, so none of them reaches the client. */
	fun <T> plain(name: String): (() -> T)? {
		if (!has(name)) return null
		val read = data[name].unsafeCast<T>()
		return { read }
	}

	fun <T> plainRequired(name: String): () -> T = plain<T>(name) ?: error("The island has no prop `$name`.")

	/** A `List` of such a type, which JSON holds as an array. */
	fun <T> plainList(name: String): (() -> List<T>)? {
		if (!has(name)) return null
		val read = data[name].unsafeCast<Array<T>>().asList()
		return { read }
	}

	fun <T> plainListRequired(name: String): () -> List<T> = plainList<T>(name) ?: error("The island has no prop `$name`.")

	fun <T> prop(name: String, serializer: KSerializer<T>): (() -> T)? {
		if (!has(name)) return null
		val read = Json.decodeFromString(serializer, stringify(data[name]))
		return { read }
	}

	fun <T> required(name: String, serializer: KSerializer<T>): () -> T = prop(name, serializer) ?: error("The island has no prop `$name`.")
}

/**
 * Hydrates the islands of the page: each pair of comments `<!--lithe:name props-->` and `<!--/lithe-->` the server wrote around a component. What is
 * outside them is never read, so a page of static parts and islands ships only the code of the islands. The first failure of an island is thrown once
 * every island is up, like [hydrate] does for a page.
 */
fun hydrateIslands(register: IslandRegistry.() -> Unit) {
	val registry = IslandRegistry().apply(register)
	val starts = ArrayList<DomComment>()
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

private const val START = "lithe:"
private const val END = "/lithe"

/** The marks of the islands under [parent], in document order. Islands don't nest, so what is between a pair holds no other. */
private fun collect(parent: Node, starts: MutableList<DomComment>) {
	var node = parent.firstChild
	while (node != null) {
		if (node is DomComment && node.data.jsStartsWith(START, 0)) starts.add(node) else collect(node, starts)
		node = node.nextSibling
	}
}

private fun hydrateIsland(start: DomComment, registry: IslandRegistry) {
	val separator = start.data.indexOf(' ')
	val name = start.data.substring(START.length, separator)
	val content = registry.contents[name] ?: error("The page holds the island `$name`, which the client doesn't know.")
	var end = start.nextSibling
	while (end != null && !(end is DomComment && end.data == END)) end = end.nextSibling
	check(end != null) { "The island `$name` has no end mark." }
	val props = IslandData(parse(start.data.substring(separator + 1)))
	val ui = DomUi(start, end)
	building { Scope().run { content(ui, props) } }
	ui.finishHydration()
}
