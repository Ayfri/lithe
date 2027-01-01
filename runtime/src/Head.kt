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

	override fun staticHtml(html: String): Unit = throw failure("`<head>` takes elements, not `StaticHtml`, which has no key.")

	override fun key(value: () -> Any?, content: () -> Unit): Unit =
		throw failure("`<head>` takes no `Key`, its elements follow the state on their own.")

	override fun <T> await(load: suspend () -> T, pending: (() -> Unit)?, catch: ((() -> Throwable) -> Unit)?, content: (() -> T) -> Unit): Unit =
		throw failure("`<head>` takes no `Await`, put the `<head>` in a component inside it.")

	override fun head(content: context(Ui) () -> Unit): Unit = throw failure("`Head` can't be inside another one.")

	override fun uniqueId(): String = throw failure("`<head>` takes no `uniqueId`, call it in the script of the component.")

	override fun tryBlock(content: () -> Unit, catch: (() -> Throwable, () -> Unit) -> Unit): Unit =
		throw failure("`<head>` takes no `Try`, put the `<head>` in a component inside it.")
}

/** What makes two head elements replace one another, from their tag and constant attributes, null for the elements that all stay. */
internal fun headKey(tag: String, attribute: (String) -> String?): String? = when (tag) {
	"title" -> tag
	"meta" -> arrayOf("name", "property", "http-equiv").firstNotNullOfOrNull { name -> attribute(name)?.let { "meta $name=$it" } }
	"link" -> "link canonical".takeIf { attribute("rel")?.lowercase() == "canonical" }
	else -> null
}

/**
 * Calls [keep] with the index of each of the [count] entries of the same [key] that stays: those of the latest block, and a single one for `title`. By
 * index, so the browser walks a native array: a list would bring `ArrayList` into a client that has no other.
 */
internal inline fun headWinners(key: String, count: Int, block: (Int) -> Int, keep: (Int) -> Unit) {
	var latest = Int.MIN_VALUE
	for (index in 0..<count) latest = maxOf(latest, block(index))
	if (key == "title") {
		for (index in count - 1 downTo 0) if (block(index) == latest) return keep(index)
	} else for (index in 0..<count) if (block(index) == latest) keep(index)
}
