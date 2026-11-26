package io.github.ayfri.lithe

/** The elements of the `@head` blocks of one page, in the order they are written. */
internal class HtmlHead {
	private class Entry(val block: Int, val key: String?, val html: String)

	private val entries = ArrayList<Entry>()
	private var blocks = 0

	fun block(content: context(Ui) () -> Unit) = content(BlockUi(blocks++))

	/** The keys the page sets, and the HTML of the elements that stay, one per line. */
	fun result(): Pair<Set<String>, String> {
		val keyed = entries.filter { it.key != null }.groupBy { it.key!! }
		val replaced = keyed.flatMapTo(HashSet()) { (key, same) -> same - headWinners(key, same) { it.block }.toSet() }
		return keyed.keys to entries.filterNot { it in replaced }.joinToString("") { it.html + "\n" }
	}

	/** Writes each element of a block apart, with the writer of the page. */
	private inner class BlockUi(private val block: Int) : Ui() {
		/** Writes the element being built, which receives its text. */
		private lateinit var writer: HtmlUi

		override fun element(tag: String, attrs: ElementScope.() -> Unit, content: () -> Unit) = add(tag, attrs) { write(tag, it, content) }

		override fun rawElement(tag: String, attrs: ElementScope.() -> Unit, html: () -> String) = add(tag, attrs) { rawElement(tag, it, html) }

		private inline fun add(tag: String, noinline attrs: ElementScope.() -> Unit, write: HtmlUi.(Map<String, String>) -> Unit) {
			val attributes = attributesOf(attrs)
			val html = StringBuilder()
			writer = HtmlUi(html)
			writer.write(attributes)
			entries += Entry(block, headKey(tag, attributes::get), html.toString())
		}

		override fun text(value: String) = writer.text(value)

		override fun text(value: () -> String) = writer.text(value())

		/** A comment has nothing to say in a head. */
		override fun comment(text: String) {}

		override fun staticHtml(html: String) = error("`@head` takes elements, not `StaticHtml`, which has no key.")

		override fun choose(branch: () -> Int, content: (Int) -> Unit) {
			val index = branch()
			if (index >= 0) content(index)
		}

		override fun key(value: () -> Any?, content: () -> Unit) = error("`@head` takes no `Key`, its elements follow the state on their own.")

		override fun <T> each(items: () -> List<T>, key: ((T) -> Any?)?, content: (() -> T) -> Unit) {
			for (item in items()) content { item }
		}

		override fun <T> await(load: suspend () -> T, pending: (() -> Unit)?, catch: ((() -> Throwable) -> Unit)?, content: (() -> T) -> Unit) =
			error("`@head` takes no `Await`, put the `@head` in a component inside it.")

		override fun head(content: context(Ui) () -> Unit) = error("`Head` can't be inside another one.")
	}
}
