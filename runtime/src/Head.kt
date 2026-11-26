package io.github.ayfri.lithe

/**
 * The content of an `@head` block, elements of the document `<head>`. A component runs its blocks before its markup, so when several set the same element
 * the latest block wins: the most deeply nested component, or the last rendered of two that don't contain each other.
 */
context(ui: Ui)
fun Head(content: context(Ui) () -> Unit) = ui.head(content)

private val META_KEYS = listOf("name", "property", "http-equiv")

/** What makes two head elements replace one another, from their tag and constant attributes, null for the elements that all stay. */
internal fun headKey(tag: String, attribute: (String) -> String?): String? = when (tag) {
	"title" -> tag
	"meta" -> META_KEYS.firstNotNullOfOrNull { name -> attribute(name)?.let { "meta $name=$it" } }
	"link" -> "link canonical".takeIf { attribute("rel").equals("canonical", ignoreCase = true) }
	else -> null
}

/** The elements that stay among [entries] of the same [key]: those of the latest block, and a single one for `title`. */
internal fun <T> headWinners(key: String, entries: List<T>, block: (T) -> Int): List<T> {
	val latest = entries.maxOf(block)
	val winners = entries.filter { block(it) == latest }
	return if (key == "title") listOf(winners.last()) else winners
}
