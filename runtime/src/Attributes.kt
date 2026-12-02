package io.github.ayfri.lithe

/**
 * What a parent gives the `*prop val attributes: Attributes<E>` of a component: the attributes and listeners it has no prop for, [E] being the element
 * they are for. As a map it computes each value when read, so what reads it follows the state the values read. `{*attributes}` writes it on an element and
 * calls [listen].
 *
 * ```html
 * <script kotlin>
 * 	import web.html.HTMLButtonElement
 *
 * 	prop val label: String
 * 	*prop val attributes: Attributes<HTMLButtonElement>
 * </script>
 *
 * <button class="action" {*attributes}>{label}</button>
 * ```
 *
 * The parent is checked against the element, `<Button label="Save" disabled={saving} data-kind="primary" @click={save()} />` is valid and `href` isn't.
 * Values aren't typed: `true` makes a bare attribute, `false` or `null` leaves it out.
 *
 * See [Rest prop](https://lithe.ayfri.com/docs/components/files#rest-prop).
 *
 * @param E the type of the element the attributes are for, such as `HTMLButtonElement`.
 */
class Attributes<out E>(
	private val reads: Map<String, () -> String?> = emptyMap(),
	private val listeners: ElementScope.() -> Unit = {},
) : AbstractMap<String, String?>() {
	override val entries: Set<Map.Entry<String, String?>> get() = reads.mapValues { it.value() }.entries

	override fun containsKey(key: String) = key in reads

	override fun get(key: String) = reads[key]?.invoke()

	/** Adds the listeners of the parent to [element], next to the ones it has. */
	fun listen(element: ElementScope) = element.listeners()
}

/**
 * This string when [condition] holds and a blank one otherwise, for the conditional entries of a list of values: `class={"btn", "active" on active}`
 * drops the blank entry, so the attribute never holds a stray space.
 *
 * ```html
 * <button class={"btn", variant, "active" on active, "disabled" on !enabled}>Save</button>
 * ```
 *
 * See [Lists of values](https://lithe.ayfri.com/docs/components/markup#lists-of-values).
 */
infix fun String.on(condition: Boolean): String = if (condition) this else ""

/**
 * The text a value renders: `null` renders nothing. Numbers print like in JavaScript on both platforms (`30.0` is `30`), so the page rendered at build time
 * matches the one the browser renders.
 */
expect fun textOf(value: Any?): String

/** The [textOf] a value, or null to leave an attribute out: `aria-*` and `data-*` attributes write `false` as text. */
fun textOrNull(value: Any?): String? = value?.let(::textOf)

/** An attribute from any value: `null` and `false` remove it, `true` makes it bare, anything else is its [textOf]. */
fun ElementScope.attrValue(name: String, value: () -> Any?) = attr(name) { attributeValue(value()) }

/** The value [attrValue] writes, for the maps of spread elements. */
fun attributeValue(value: Any?): String? = when (value) {
	null, false -> null
	true -> ""
	else -> textOf(value)
}

/**
 * The entries of a list, `class={a, b}` in markup or `${a, b}` in CSS: `null` and blank ones are dropped and the words of the others, which ASCII
 * whitespace separates like in HTML, are joined with single spaces. It runs for every element of a list that updates, so it walks the characters instead
 * of splitting with a regex, which also puts Kotlin's regex engine in the client (13 KB minified on `examples/features/markup`) and whose `\s` differs
 * between the two platforms.
 */
fun spaced(vararg entries: Any?): String = buildString {
	for (entry in entries) {
		val text = textOf(entry)
		var word = -1
		for (index in 0..text.length) {
			if (index == text.length || text[index] == ' ' || text[index] in '\t'..'\r') {
				if (word < 0) continue
				if (isNotEmpty()) append(' ')
				appendRange(text, word, index)
				word = -1
			} else if (word < 0) word = index
		}
	}
}

/** One declaration of a `style` attribute, a `null` value leaves it out. */
fun styleEntry(property: String, value: Any?): String? = value?.let { "$property:${textOf(it)}" }

fun styleEntry(property: Pair<String, Any?>): String? = styleEntry(property.first, property.second)

/** A map spreads its entries: `style={styles}` looks like the shorthand of a property, the type tells them apart. */
fun styleEntry(@Suppress("UNUSED_PARAMETER") name: String, styles: Map<String, Any?>): String? = styleEntry(styles)

fun styleEntry(styles: Map<String, Any?>): String? = joinStyles(*styles.map { (property, value) -> styleEntry(property, value) }.toTypedArray())

/** The `style` attribute made of declaration lists, `null` when there is none. */
fun joinStyles(vararg styles: String?): String? =
	styles.mapNotNull { it?.trim()?.trimEnd(';')?.takeIf(String::isNotEmpty) }.joinToString(";").ifEmpty { null }
