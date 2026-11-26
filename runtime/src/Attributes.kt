package io.github.ayfri.lithe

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

/** The entries of a `${a, b}` list: `null` and blank ones are dropped, the others joined with single spaces. */
fun spaced(vararg entries: Any?): String = entries.map(::textOf).filter { it.isNotBlank() }.joinToString(" ")

/** The value of an attribute that uses `$name` or `${...}`: no leading, trailing or doubled spaces. */
fun normalizeSpaces(value: String): String = value.split(WHITESPACE).filter { it.isNotEmpty() }.joinToString(" ")

private val WHITESPACE = Regex("\\s+")

/** One declaration of a `style` attribute, a `null` value leaves it out. */
fun styleEntry(property: String, value: Any?): String? = value?.let { "$property:${textOf(it)}" }

fun styleEntry(property: Pair<String, Any?>): String? = styleEntry(property.first, property.second)

/** A map spreads its entries: `@style={styles}` looks like the shorthand of a property, the type tells them apart. */
fun styleEntry(@Suppress("UNUSED_PARAMETER") name: String, styles: Map<String, Any?>): String? = styleEntry(styles)

fun styleEntry(styles: Map<String, Any?>): String? = joinStyles(*styles.map { (property, value) -> styleEntry(property, value) }.toTypedArray())

/** The `style` attribute made of declaration lists, `null` when there is none. */
fun joinStyles(vararg styles: String?): String? =
	styles.mapNotNull { it?.trim()?.trimEnd(';')?.takeIf(String::isNotEmpty) }.joinToString(";").ifEmpty { null }
