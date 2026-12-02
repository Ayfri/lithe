package io.github.ayfri.lithe.compiler.editor

/** The last day of "early 2025", the Baseline Lithe targets: a feature that reached Baseline later isn't in every browser a site supports. */
private const val BROWSER_TARGET = "2025-01-31"

/**
 * When a web feature reached [Baseline](https://web.dev/baseline): [since] is the day every browser had it, and [widely] the day it had been long enough
 * to be taken for granted. Both are null for a feature some browsers lack.
 */
data class Baseline(val since: String?, val widely: String?)

/** What the documentation says about a piece of the web platform, [summary] in Markdown. */
data class WebDoc(val summary: String, val url: String? = null, val baseline: Baseline? = null, val deprecated: Boolean = false)

enum class CssKind { Property, AtRule, PseudoClass, PseudoElement, Function }

/** The documentation of HTML and CSS, from the editor that runs the server when it ships one. */
interface WebDocumentation {
	/** Where the documentation is read from, which the server logs, or null without any. */
	val origin: String? get() = null

	fun element(tag: String): WebDoc? = null

	/** The attribute [name] of the [tag] elements, or of every element. */
	fun attribute(tag: String?, name: String): WebDoc? = null

	fun event(name: String): WebDoc? = null

	fun css(kind: CssKind, name: String): WebDoc? = null

	/** The names of a kind of CSS feature. */
	fun cssNames(kind: CssKind): Collection<String> = emptyList()

	/**
	 * The Markdown about the declaration [name] of a library: qualified, such as `web.html.HTMLElement`, or simple for what every file sees without an
	 * import.
	 */
	fun library(name: String): String? = null

	/** The Markdown about the member [name] read on a value of the type [receiver], null when the file doesn't tell that type. */
	fun member(receiver: String?, name: String): String? = null

	/** The MDN page of the member [name] of the browser interface [receiver], which no Kotlin library carries: theirs only link to it. */
	fun browserMember(receiver: String, name: String): String? = null

	/** The members and extensions a value of the type [receiver] takes, the ones of the type itself first. */
	fun members(receiver: String): List<LibraryMember> = emptyList()

	data object None : WebDocumentation
}

/** A member or an extension of a library: its [name], its [signature] without its body, and whether it is a [function]. */
class LibraryMember(val name: String, val signature: String, val function: Boolean)

/** The documentation under [title], with what a site has to know before using the feature. */
fun WebDoc.markdown(title: String): String = listOfNotNull(
	title,
	"**Deprecated.**".takeIf { deprecated },
	summary,
	baseline?.let { baseline ->
		val since = baseline.since
		val status = when {
			since == null -> "Baseline: limited availability, some browsers lack it"
			baseline.widely != null -> "Baseline: widely available since ${baseline.widely}"
			else -> "Baseline: newly available since $since"
		}
		val outside = since == null || since > BROWSER_TARGET
		if (outside) "$status. **Outside Lithe's browser target, Baseline early 2025**: the page has to work without it." else status
	},
	url?.let { "[MDN]($it)" },
).joinToString("\n\n")
