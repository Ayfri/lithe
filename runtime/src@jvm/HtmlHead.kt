package io.github.ayfri.lithe

/** The elements of the `<head>` blocks of one page, in the order they are written. */
internal class HtmlHead {
	private class Entry(val block: Int, val key: String?, val html: String)

	private val entries = ArrayList<Entry>()
	private var blocks = 0

	fun block(content: context(Ui) () -> Unit) = content(BlockUi(blocks++))

	/** The point [rollBack] goes back to. */
	fun mark() = entries.size

	/** Takes back the elements written since [mark], the ones of a `@try` content that failed. */
	fun rollBack(mark: Int) {
		while (entries.size > mark) entries.removeLast()
	}

	/** The keys the page sets, and the HTML of the elements that stay, one per line. */
	fun result(): Pair<Set<String>, String> {
		val keyed = entries.filter { it.key != null }.groupBy { it.key!! }
		val replaced = keyed.flatMapTo(HashSet()) { (key, same) ->
			val winners = HashSet<Entry>()
			headWinners(key, same.size, { same[it].block }) { winners += same[it] }
			same - winners
		}
		return keyed.keys to entries.filterNot { it in replaced }.joinToString("") { it.html + "\n" }
	}

	/** Writes each element of a block apart, with the writer of the page. */
	private inner class BlockUi(private val block: Int) : HeadUi() {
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

		override fun choose(branch: () -> Int, content: (Int) -> Unit) {
			val index = branch()
			if (index >= 0) content(index)
		}

		override fun <T> each(items: () -> List<T>, key: ((T) -> Any?)?, content: (() -> T) -> Unit) {
			for (item in items()) content { item }
		}
	}
}
