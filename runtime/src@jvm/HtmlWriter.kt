package io.github.ayfri.lithe

import java.util.concurrent.CompletableFuture
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

private val VOID_ELEMENTS = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr")
/** What ends each raw text element in HTML: its name followed by whitespace, `/` or `>`. One at the very end is refused too. */
private val RAW_TEXT_END_TAGS = listOf("script", "style").associateWith { Regex("</$it(?![^\\t\\n\\u000C\\r />])", RegexOption.IGNORE_CASE) }
private val SCRIPT_START = Regex("<script[\\t\\n\\u000C\\r />]", RegexOption.IGNORE_CASE)

/**
 * `<!--` then `<script` without `-->` between, after which `</script>` ends nothing. One regex for both takes seconds on thousands of `<!--`.
 */
private fun escapesTwice(script: String) =
	script.split("-->").any { part -> part.indexOf("<!--").let { it >= 0 && SCRIPT_START.containsMatchIn(part.substring(it)) } }

/** The `type` of a `<script>` that holds JSON, which the browser never runs as a script. */
private val JSON_SCRIPT = Regex("\\s*(?:application/(?:[\\w.-]+\\+)?json|importmap|speculationrules)\\s*(?:;.*)?", RegexOption.IGNORE_CASE)
private val NEWLINE_DROPPING_ELEMENTS = setOf("pre", "textarea", "listing")
/** The elements whose content the parser reads as text, where a comment would show. */
private val TEXT_ONLY_ELEMENTS = RAW_TEXT_END_TAGS.keys + "textarea" + "title"
private const val FORBIDDEN_IN_NAMES = "\"'<>/="
/** The comments and tags of written HTML, whose attribute values may hold a `>`, and the blanks HTML collapses. */
private val MARKUP = Regex("<!--[\\s\\S]*?-->|<(?:\"[^\"]*\"|[^>\"])*+>")
private val BLANKS = Regex("[\\t\\n\\u000C\\r ]+")

/**
 * The attributes a compiled bound `<select>` gives the render, a `<select multiple>` the second one. Each of its values is ended by the unit separator,
 * which no value holds, so an empty list and a list of the empty value differ.
 */
private const val SELECT_VALUE = "lithe:value"
private const val SELECT_VALUES = "lithe:values"
private const val SEPARATOR = "\u001f"

/** The comment before the markup an island is given, `/lithe-slot` after it, see `DomUi.slot`. */
private const val SLOT = "lithe-slot"

/**
 * Writes the HTML of a page into [out] as the components run, and collects its `<head>` blocks in [pageHead]. The content of a component named in
 * [islands] is written between two comments, the first one holding the props [islands] writes for it.
 */
internal class HtmlUi(
	private var out: StringBuilder,
	val pageHead: HtmlHead = HtmlHead(),
	private val islands: Map<String, (IslandProps) -> Unit> = emptyMap(),
	val request: PageRequest? = null,
	/** Takes the contents of `@await` the page is sent without, null for a page that waits for them all. */
	val later: LaterParts? = null,
) : Ui() {
	/** Text is not escaped inside `<script>` and `<style>`. */
	private var inRawText = false

	/** Set inside one of [TEXT_ONLY_ELEMENTS]. */
	private var inTextOnly = false

	/**
	 * Set where the content of an `@await` has to come with the page: inside a text, in SVG and MathML, whose elements a `<template>` reads as HTML, and in a
	 * `@try`, whose fallback would be too late.
	 */
	private var inPlace = false

	/** Islands don't nest: what an island renders is hydrated with it. */
	private var inIsland = false

	/** Whether the page holds an island, so a server knows whether it needs the client. */
	var hasIslands = false
		private set

	/** Whether the browser runs what is being written again, in the same order, while it hydrates. */
	private var replayed = islands.isEmpty()
	private var replayedIds = 0
	private var serverIds = 0

	/** `_1` is an id the browser draws too, `_s1` one of code it never runs, so the two counts can't give the same. */
	override fun uniqueId() = if (replayed) "_${++replayedIds}" else "_s${++serverIds}"

	private inline fun replaying(value: Boolean, block: () -> Unit) {
		val outer = replayed
		replayed = value
		try {
			block()
		} finally {
			replayed = outer
		}
	}

	override fun element(tag: String, attrs: ElementScope.() -> Unit, content: () -> Unit) = write(tag, attributesOf(attrs), content)

	override fun rawElement(tag: String, attrs: ElementScope.() -> Unit, html: () -> String) = rawElement(tag, attributesOf(attrs), html)

	fun rawElement(tag: String, attributes: Map<String, String>, html: () -> String) = write(tag, attributes) { out.append(html()) }

	override fun text(value: String) {
		if (inRawText) out.append(value) else out.appendEscaped(value, attribute = false)
	}

	override fun text(value: () -> String) = text(value())

	override fun comment(text: String) {
		out.append("<!--").append(text).append("-->")
	}

	override fun staticHtml(html: String) {
		out.append(html)
	}

	override fun choose(branch: () -> Int, content: (Int) -> Unit) {
		val index = branch()
		if (index >= 0) content(index)
	}

	/** A static page is built once, so there is no change to rebuild on. */
	override fun key(value: () -> Any?, content: () -> Unit) = content()

	override fun <T> each(items: () -> List<T>, key: ((T) -> Any?)?, content: (() -> T) -> Unit) {
		for (item in items()) content { item }
	}

	/** The comments tell the browser which nodes it replaces once it has the value again, see `DomUi.await`. */
	override fun <T> await(load: suspend () -> T, pending: (() -> Unit)?, catch: ((() -> Throwable) -> Unit)?, content: (() -> T) -> Unit) {
		/** The loader may resume on another thread, the page goes on being written on this one. */
		val loaded = CompletableFuture<Result<T>>()
		load.startCoroutine(Continuation(EmptyCoroutineContext, loaded::complete))
		fun show() = replaying(false) {
			loaded.get().fold({ value -> content { value } }) { error -> if (catch == null) throw error else catch { error } }
		}
		/** The markup given to an island has to be written in its turn, see [island]. */
		val later = later.takeIf { pending != null && !inPlace && slots.isNullOrEmpty() }
		if (later == null || later.isInTime(loaded)) {
			comment("[")
			show()
			return comment("]")
		}
		val outerIsland = inIsland
		val outerPicked = picked
		val number = later.add(loaded) {
			out = StringBuilder()
			inIsland = outerIsland
			picked = outerPicked
			show()
			out.toString()
		}
		comment("[$number")
		replaying(false) { pending!!() }
		comment("]$number")
	}

	override fun head(content: context(Ui) () -> Unit) {
		if (later?.sent != true) pageHead.block(content)
		else if (!inIsland) later.fail(failure("A `<head>` in an `@await` with a `@pending` comes after the one of the page is sent, so it is left out: without `@pending` the page waits."))
	}

	/**
	 * What the content wrote before it threw is taken back, its `<head>` elements included, so the page holds the fallback alone. Any [Throwable] is taken,
	 * like the browser does, so a `TODO()` shows the fallback on both sides.
	 *
	 * Comments around what shows keep the hydration of the content inside it. A page of islands has none outside them, which nothing hydrates.
	 */
	override fun tryBlock(content: () -> Unit, catch: (() -> Throwable, () -> Unit) -> Unit) {
		val marked = (this.islands.isEmpty() || inIsland) && !inTextOnly
		if (marked) comment("[")
		val mark = out.length
		val headMark = pageHead.mark()
		val rawText = inRawText
		val textOnly = inTextOnly
		val place = inPlace
		val islands = hasIslands
		val slotsWritten = writtenSlots
		inPlace = true
		try {
			content()
		} catch (error: Throwable) {
			out.setLength(mark)
			pageHead.rollBack(headMark)
			inRawText = rawText
			inTextOnly = textOnly
			hasIslands = islands
			writtenSlots = slotsWritten
			/** The ids the content drew stay drawn: the browser draws the same ones before it throws, then builds the fallback apart. */
			replaying(false) { catch({ error }) {} }
		}
		inPlace = place
		if (marked) comment("]")
	}

	/** The markup props of the island being written, by name, null outside one and inside a component it renders. */
	private var slots: MutableMap<String, () -> Unit>? = null

	/** The ones of [slots] written in place, the others go in a `<template>` after the island. */
	private var writtenSlots = emptySet<String>()

	override fun island(name: String, props: Map<String, (() -> Any?)?>, content: () -> Unit) {
		val write = islands[name]
		val outerSlots = slots
		slots = null
		if (write == null || inIsland) return try {
			content()
		} finally {
			slots = outerSlots
		}
		val written = IslandProps(name, props).also(write)
		out.append("<!--lithe:").append(name).append(' ').append(written.json()).append("-->")
		inIsland = true
		hasIslands = true
		val given = LinkedHashMap<String, () -> Unit>()
		slots = given
		writtenSlots = emptySet()
		try {
			replaying(true) { content() }
		} finally {
			inIsland = false
			slots = outerSlots
		}
		out.append("<!--/lithe-->")
		for ((slot, markup) in given) if (slot !in writtenSlots) {
			out.append("<template lithe-slot=\"").append(slot).append("\">")
			markup()
			out.append("</template>")
		}
	}

	override fun islandSlot(name: String, content: (() -> Unit)?): (() -> Unit)? {
		val given = slots ?: return content
		if (content == null) return null
		given[name] = content
		return {
			writtenSlots += name
			comment(SLOT)
			replaying(false) { content() }
			comment("/$SLOT")
		}
	}

	/** The values the `<select>` being written picks, the options that hold one are written `selected`. */
	private var picked: List<String>? = null

	fun write(tag: String, given: Map<String, String>, content: () -> Unit) {
		val outerPicked = picked
		/**
		 * A textarea and a select have no `value` attribute, their text and their picked option show what a spread gives them. A bound select gives its
		 * value in an attribute of its own, which the HTML never sees.
		 */
		val value = given["value"]
		val written = if (tag == "textarea") value else null
		val attributes = when {
			tag == "select" && (value != null || SELECT_VALUE in given || SELECT_VALUES in given) -> {
				picked = given[SELECT_VALUES]?.split(SEPARATOR)?.dropLast(1) ?: listOfNotNull(given[SELECT_VALUE] ?: value)
				given - SELECT_VALUE - SELECT_VALUES - "value"
			}
			tag == "option" && picked?.contains(value) == true && "selected" !in given -> given + ("selected" to "")
			written != null -> given - "value"
			else -> given
		}
		try {
			writeElement(tag, attributes, if (written == null) content else ({ textareaValue(written, content) }))
		} finally {
			if (tag == "select") picked = outerPicked
		}
	}

	/** Writes [value] where the [content] of a `<textarea>` goes. With both, the browser would hydrate a text the server didn't write. */
	private fun textareaValue(value: String, content: () -> Unit) {
		val start = out.length
		content()
		require(out.length == start) { "A `<textarea>` takes its text from its content or from `value`, not from both." }
		text(value)
	}

	/** Marks an option without `value` once its [text][content] is written, which is then its value: tags and comments aside, blanks collapsed. */
	private fun pickByText(content: Int) {
		val written = out.substring(content).replace(MARKUP, "").replace("&lt;", "<").replace("&#13;", "\r").replace("&amp;", "&")
		if (written.replace(BLANKS, " ").trim(' ') in picked.orEmpty()) out.insert(content - 1, " selected")
	}

	private fun writeElement(tag: String, attributes: Map<String, String>, content: () -> Unit) {
		out.append('<').append(tag)
		for ((name, value) in attributes) {
			/** The names of a spread map can come from data, and any of these characters would end the name and start more markup. */
			require(name.isNotEmpty() && name.none { it <= ' ' || it in FORBIDDEN_IN_NAMES }) { "`$name` isn't an attribute name." }
			out.append(' ').append(name)
			if (value.isNotEmpty()) out.append("=\"").appendEscaped(value, attribute = true).append('"')
		}
		out.append('>')
		if (tag in VOID_ELEMENTS) return

		val start = out.length
		val outer = inRawText
		val outerTextOnly = inTextOnly
		val outerPlace = inPlace
		val endTag = RAW_TEXT_END_TAGS[tag]
		if (endTag != null) inRawText = true
		if (tag in TEXT_ONLY_ELEMENTS) inTextOnly = true
		if (inTextOnly || tag == "svg" || tag == "math") inPlace = true
		content()
		inRawText = outer
		inTextOnly = outerTextOnly
		inPlace = outerPlace
		if (tag == "option" && picked != null && "value" !in attributes && "selected" !in attributes) pickByText(start)
		/** The whole content, since several texts can spell the end tag together. */
		if (endTag != null && (endTag.find(out, start) != null || tag == "script" && escapesTwice(out.substring(start)))) {
			require(tag == "script" && attributes["type"]?.let(JSON_SCRIPT::matches) == true) {
				"The content of <$tag> can't contain its own end tag" + if (tag == "script") ", nor `<!--` followed by `<script`." else "."
			}
			/**
			 * JSON only holds `<` in its strings, where `\u003c` is the same character. Text that breaks nothing stays as written, so the browser still
			 * recognises a `<head>` script by it while hydrating.
			 */
			out.replace(start, out.length, out.substring(start).replace("<", "\\u003c"))
		}
		/** The parser drops one newline right after these start tags, so a content that starts with one needs a second. */
		if (tag in NEWLINE_DROPPING_ELEMENTS && out.length > start && out[start] == '\n') out.insert(start, '\n')
		out.append("</").append(tag).append('>')
	}
}

/** The attributes [attrs] gives an element, with the values they have now. */
internal fun attributesOf(attrs: ElementScope.() -> Unit): Map<String, String> = HtmlElementScope().apply(attrs).values

private class HtmlElementScope : ElementScope() {
	val values = LinkedHashMap<String, String>()

	override fun attr(name: String, value: String?) {
		if (value == null) values.remove(name) else values[name] = value
	}

	override fun attr(name: String, value: () -> String?) = attr(name, value())

	override fun attributes(values: SpreadValues.() -> Unit) {
		this.values.clear()
		val spread = SpreadValues().apply(values)
		for (index in spread.names.indices) spread.values[index]?.let { this.values[spread.names[index]] = it }
	}

	override fun on(type: String, listener: () -> Unit) {}
}

/**
 * Appends [text] escaped for an HTML text node, or for a double-quoted attribute value when [attribute] is true.
 *
 * Text escapes only `&` and `<`, attribute values only `&` and `"`: the shortest output that parses back to the same string.
 * A carriage return is written `&#13;` in both, since the parser turns a literal `\r\n` or `\r` into `\n`.
 */
fun StringBuilder.appendEscaped(text: String, attribute: Boolean): StringBuilder {
	/** The runs between escapes are appended whole. */
	var written = 0
	for (index in text.indices) {
		val escaped = when (text[index]) {
			'&' -> "&amp;"
			'<' if !attribute -> "&lt;"
			'"' if attribute -> "&quot;"
			'\r' -> "&#13;"
			else -> continue
		}
		append(text, written, index).append(escaped)
		written = index + 1
	}
	return if (written == 0) append(text) else append(text, written, text.length)
}
