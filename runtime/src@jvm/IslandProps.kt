package io.github.ayfri.lithe

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The biggest integer from which a double still holds every one below it. */
private const val EXACT = 1L shl 53

private val json = Json { allowSpecialFloatingPointValues = true }

/**
 * The props an island gets from a server render, written as the JSON object the browser reads them from. A generated function per island lists its props
 * with their serializers: [prop] writes the ones the parent gave, [slot] the markup it gave, [unsupported] the ones that can't cross to the browser.
 */
class IslandProps internal constructor(private val component: String, private val values: Map<String, (() -> Any?)?>) {
	private val written = LinkedHashMap<String, JsonElement>()

	@Suppress("UNCHECKED_CAST")
	fun <T> prop(name: String, serializer: KSerializer<T>) {
		val value = values[name] ?: return
		written[name] = json.encodeToJsonElement(serializer, value() as T).exact()
	}

	/**
	 * The browser reads a JSON number as a double, exact up to 2^53, so a bigger integer is written as text, as are `NaN` and the infinities, which JSON
	 * has no number for. `IslandDecoder` and `IslandData.number` read them back.
	 */
	private fun JsonElement.exact(): JsonElement = when (this) {
		is JsonObject -> JsonObject(mapValues { it.value.exact() })
		is JsonArray -> JsonArray(map { it.exact() })
		/** An integer that no `Long` reads is a `ULong` above `Long.MAX_VALUE`. */
		is JsonPrimitive -> {
			val asText = content.toLongOrNull()?.let { it < -EXACT || it > EXACT } ?: (content.toULongOrNull() != null || content.toDoubleOrNull()?.isFinite() == false)
			if (!isString && asText) JsonPrimitive(content) else this
		}
	}

	/** Markup without parameters, which the page holds as HTML: the props only tell that the parent gave some. */
	fun slot(name: String) {
		if (values[name]?.invoke() != null) written[name] = JsonPrimitive(1)
	}

	fun unsupported(name: String) {
		check(values[name] == null) {
			"The prop `$name` of `$component` holds a function or markup with parameters, which a server component can't give to the browser: the component that gives it " +
				"has to run in the browser too (it needs a state or an event), or give plain data."
		}
	}

	/** Without `<` and `>`, which only occur in strings, so that the text can't end the comment that holds it. */
	internal fun json() = JsonObject(written).toString().replace("<", "\\u003c").replace(">", "\\u003e")
}
