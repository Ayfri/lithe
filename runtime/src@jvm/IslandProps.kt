package io.github.ayfri.lithe

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * The props an island gets from a server render, written as the JSON object the browser reads them from. A generated function per island lists its props
 * with their serializers: [prop] writes the ones the parent gave, [unsupported] the ones that can't cross to the browser.
 */
class IslandProps internal constructor(private val component: String, private val values: Map<String, (() -> Any?)?>) {
	private val written = LinkedHashMap<String, JsonElement>()

	@Suppress("UNCHECKED_CAST")
	fun <T> prop(name: String, serializer: KSerializer<T>) {
		val value = values[name] ?: return
		written[name] = Json.encodeToJsonElement(serializer, value() as T)
	}

	fun unsupported(name: String) {
		check(values[name] == null) {
			"The prop `$name` of `$component` holds a function or content, which a server component can't give to the browser: the component that gives it " +
				"has to run in the browser too (it needs a state or an event), or give plain data."
		}
	}

	/** Without `<` and `>`, which only occur in strings, so that the text can't end the comment that holds it. */
	internal fun json() = JsonObject(written).toString().replace("<", "\\u003c").replace(">", "\\u003e")
}
