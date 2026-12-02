package io.github.ayfri.lithe

/**
 * The content of a `<head>` of a component: elements of the head of the document, such as the title, meta tags and the canonical link. Values that read
 * state update in the browser when it changes. A component runs its blocks before its markup, so when several set the same element the latest block wins:
 * the most deeply nested component, or the last rendered of two that don't contain each other.
 *
 * ```html
 * <head>
 * 	<title>{post.title} - Blog</title>
 * 	<meta name="description" content={post.summary}>
 * </head>
 * ```
 *
 * See [Head and SEO](https://lithe.ayfri.com/docs/components/head) and [Which one wins](https://lithe.ayfri.com/docs/components/head#which-one-wins).
 */
context(ui: Ui)
fun Head(content: context(Ui) () -> Unit) = ui.head(content)

/** Where one `<head>` block builds, which takes elements only. */
internal abstract class HeadUi : Ui() {
	/** A comment has nothing to say in a head. */
	override fun comment(text: String) {}

	override fun staticHtml(html: String): Unit = error("`<head>` takes elements, not `StaticHtml`, which has no key.")

	override fun key(value: () -> Any?, content: () -> Unit): Unit =
		error("`<head>` takes no `Key`, its elements follow the state on their own.")

	override fun <T> await(load: suspend () -> T, pending: (() -> Unit)?, catch: ((() -> Throwable) -> Unit)?, content: (() -> T) -> Unit): Unit =
		error("`<head>` takes no `Await`, put the `<head>` in a component inside it.")

	override fun head(content: context(Ui) () -> Unit): Unit = error("`Head` can't be inside another one.")

	override fun tryBlock(content: () -> Unit, catch: (() -> Throwable, () -> Unit) -> Unit): Unit =
		error("`<head>` takes no `Try`, put the `<head>` in a component inside it.")
}

private val META_KEYS = listOf("name", "property", "http-equiv")

/** What makes two head elements replace one another, from their tag and constant attributes, null for the elements that all stay. */
internal fun headKey(tag: String, attribute: (String) -> String?): String? = when (tag) {
	"title" -> tag
	"meta" -> META_KEYS.firstNotNullOfOrNull { name -> attribute(name)?.let { "meta $name=$it" } }
	"link" -> "link canonical".takeIf { attribute("rel")?.lowercase() == "canonical" }
	else -> null
}

/** The elements that stay among [entries] of the same [key]: those of the latest block, and a single one for `title`. */
internal fun <T> headWinners(key: String, entries: List<T>, block: (T) -> Int): List<T> {
	val latest = entries.maxOf(block)
	val winners = entries.filter { block(it) == latest }
	return if (key == "title") listOf(winners.last()) else winners
}
