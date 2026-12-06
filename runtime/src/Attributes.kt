package io.github.ayfri.lithe

/**
 * What a parent gives the `*prop val attributes: Attributes<E>` of a component: the attributes and listeners it has no prop for, [E] being the element
 * they are for. It computes a value when read, so what reads it follows the state that value reads. `{*attributes}` writes it on an element and calls
 * [listen]. It isn't a `Map`, which brings the hash map classes of Kotlin into the client.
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
	private vararg val given: RestAttribute,
	private val listeners: ElementScope.() -> Unit = {},
) {
	/** The value of the attribute [name], null when it is left out or the parent gave none. */
	operator fun get(name: String): String? = given.firstOrNull { it.name == name }?.read?.invoke()

	/** Whether the parent gave the attribute [name]. */
	operator fun contains(name: String) = given.any { it.name == name }

	internal fun putInto(values: SpreadValues) {
		for (attribute in given) values.put(attribute.name, attribute.read())
	}

	/** Adds the listeners of the parent to [element], next to the ones it has. */
	fun listen(element: ElementScope) = element.listeners()
}

/** One attribute of an [Attributes], [read] gives its value. */
class RestAttribute(internal val name: String, internal val read: () -> String?)

/**
 * The attributes of an element that spreads, in the order their names first came, a later value winning. Two lists rather than a map: an element has few
 * attributes, and a Kotlin map brings its hash map classes into the client.
 */
class SpreadValues internal constructor() {
	internal val names = ArrayList<String>()
	internal val values = ArrayList<String?>()

	/** Sets the attribute [name], a `null` [value] leaves it out. */
	fun put(name: String, value: String?) {
		val index = names.indexOf(name)
		if (index < 0) {
			names.add(name)
			values.add(value)
		} else values[index] = value
	}

	operator fun get(name: String): String? = values.getOrNull(names.indexOf(name))

	fun putAll(map: Map<String, String?>) {
		for ((name, value) in map) put(name, value)
	}

	fun putAll(attributes: Attributes<*>) = attributes.putInto(this)

	/** The pairs of a spread written `{*mapOf(a to b)}`, which the compiler hands here so no map is built. */
	fun putAll(vararg pairs: Pair<String, String?>) {
		for ((name, value) in pairs) put(name, value)
	}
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

fun styleEntry(styles: Map<String, Any?>): String? {
	var joined: String? = null
	for ((property, value) in styles) joined = joinStyles(joined, styleEntry(property, value))
	return joined
}

/** The `style` attribute made of declaration lists, `null` when there is none. Joined by hand: a list and `joinToString` bring `ArrayList` into a client. */
fun joinStyles(vararg styles: String?): String? {
	var joined = ""
	for (style in styles) {
		val declarations = style?.trim()?.trimEnd(';') ?: continue
		if (declarations.isNotEmpty()) joined = if (joined.isEmpty()) declarations else "$joined;$declarations"
	}
	return joined.ifEmpty { null }
}
