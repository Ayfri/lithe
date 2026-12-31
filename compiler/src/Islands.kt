package io.github.ayfri.lithe.compiler

/**
 * The code that moves the props of a component, an island of a page, from the server render to the browser: [jvm] writes the props a parent gave into
 * the marker of the island, [js] reads them back and renders the component with them. Both are files of the package of the component, so the types its
 * props name resolve as they do there.
 */
class IslandCode(val jvm: String, val js: String)

/** The name of the function of the generated files of the component [name], which the server and the client entry points call. */
fun islandFunction(name: String) = "litheIsland$name"

/** The qualified name of the island function of [source]. */
fun islandCall(source: LitheSource) = qualifiedCode(source, islandFunction(source.componentName))

/** [name] qualified by the package of [source], written so that no name of the package is taken for a keyword: `` `in`.CardStyles ``. */
fun qualifiedCode(source: LitheSource, name: String) = source.packageName.split('.').filter { it.isNotEmpty() }.joinToString("") { "`$it`." } + name

/** The types JSON holds as they are, which the client reads without a serializer, since the serialization library is most of what it would ship. */
private val PLAIN_TYPE = Regex("(?:String|Int|Double|Float|Short|Byte|Boolean)\\??")

/** A list of those, JSON holds it as an array. A nullable list is left to the serializer, since an array can't tell `null` from a missing prop. */
private val PLAIN_LIST = Regex("List\\s*<\\s*((?:String|Int|Double|Float|Short|Byte|Boolean)\\??)\\s*>")

private val FRACTIONS = setOf("Double", "Float")

private val COLLECTION = Regex("^(?:kotlin\\.collections\\.)?(List|MutableList|Collection|Iterable|Set|MutableSet|Map|MutableMap)\\s*<(.*)>$")
private val PRIMITIVES = setOf("String", "Int", "Long", "Double", "Float", "Boolean", "Short", "Byte", "Char")
private val CLASS_NAME = Regex("^(?:[a-z]\\w*\\.)*[A-Z]\\w*(?:\\.[A-Z]\\w*)*$")

/** The type arguments of [text] split at the commas that sit outside every `<>`. */
private fun typeArguments(text: String): List<String> {
	val arguments = ArrayList<String>()
	var depth = 0
	var start = 0
	for ((index, char) in text.withIndex()) when (char) {
		'<' -> depth++
		'>' -> depth--
		',' -> if (depth == 0) {
			arguments += text.substring(start, index).trim()
			start = index + 1
		}
	}
	return arguments + text.substring(start).trim()
}

/**
 * The code of the serializer of [type] for the browser, written out: the collections, the nullables, the primitives and the companion of a class. The call
 * `serializer<T>()` finds a serializer when the page runs on JavaScript, which brings every serializer of the library into the client, the ones of `Instant`,
 * `Uuid`, `Duration` and the unsigned numbers included, about 75 KB. A type that is none of these, a generic class, is left to it.
 */
internal fun serializerCode(type: String): String {
	val text = type.trim()
	if (text.endsWith("?")) return "${serializerCode(text.dropLast(1))}.nullable"
	if (text in PRIMITIVES) return "$text.serializer()"
	if (CLASS_NAME.matches(text)) return "$text.serializer()"
	val collection = COLLECTION.matchEntire(text)
	if (collection != null) {
		val (kind, inside) = collection.destructured
		val arguments = typeArguments(inside).map(::serializerCode)
		val code = when (kind) {
			"Map", "MutableMap" -> if (arguments.size == 2) "MapSerializer(${arguments[0]}, ${arguments[1]})" else null
			"Set", "MutableSet" -> if (arguments.size == 1) "SetSerializer(${arguments[0]})" else null
			else -> if (arguments.size == 1) "ListSerializer(${arguments[0]})" else null
		}
		if (code != null) return code
	}
	return "serializer<$text>()"
}

/**
 * The generated files of an island. A prop is written with the serializer of its type, which a `@Serializable` class of the app needs the serialization
 * plugin for. Markup without parameters is HTML of the page, which the browser takes from there. A function, markup with parameters or the rest prop
 * can't be written, a parent that gives one is an error.
 */
internal fun islandCode(source: LitheSource, file: LitheFile, browser: BrowserCode): IslandCode {
	val function = islandFunction(source.componentName)
	val header = buildString {
		if (source.packageName.isNotEmpty()) append("package ").append(source.packageName.split('.').joinToString(".", transform = ::identifier)).append("\n\n")
	}
	val slots = file.props.filter(::isSlotProp)
	val supported = file.props.filter { !it.rest && !isComposableType(it.type.code) && "->" !in it.type.code }
	val unsupported = file.props - supported.toSet() - slots.toSet()

	val serverImports = listOf("io.github.ayfri.lithe.IslandProps", "kotlinx.serialization.serializer").map { "import $it" } +
		file.imports.filterNot { it in browser.browserImports }.map { it.code.code }
	val jvm = buildString {
		append("@file:Suppress(\"UNUSED_IMPORT\")\n\n").append(header)
		for (line in serverImports) append(line).append('\n')
		append("\nfun $function(props: IslandProps) {\n")
		for (prop in supported) append("\tprops.prop(${literal(prop.name)}, serializer<${prop.type.code.trim()}>())\n")
		for (prop in slots) append("\tprops.slot(${literal(prop.name)})\n")
		for (prop in unsupported) append("\tprops.unsupported(${literal(prop.name)})\n")
		append("}\n")
	}

	val clientImports = listOf(
		"io.github.ayfri.lithe.IslandData", "io.github.ayfri.lithe.Ui", "kotlinx.serialization.builtins.ListSerializer", "kotlinx.serialization.builtins.MapSerializer",
		"kotlinx.serialization.builtins.SetSerializer", "kotlinx.serialization.builtins.nullable", "kotlinx.serialization.builtins.serializer",
		"kotlinx.serialization.serializer",
	).map { "import $it" } + file.imports.map { it.code.code }
	val js = buildString {
		append("@file:Suppress(\"UNUSED_IMPORT\")\n\n").append(header)
		for (line in clientImports) append(line).append('\n')
		append("\ncontext(_: Ui)\nfun $function(props: IslandData) {\n")
		append("\t${identifier(source.componentName)}(")
		val arguments = supported.map { prop ->
			val type = prop.type.code.trim()
			val required = if (prop.default == null) "Required" else ""
			val item = PLAIN_LIST.matchEntire(type)?.groupValues?.get(1)
			/** `NaN` and the infinities cross as text, which only these types hold. */
			val plain = if ((item ?: type).removeSuffix("?") in FRACTIONS) "number" else "plain"
			val read = when {
				PLAIN_TYPE.matches(type) -> "props.$plain$required<$type>(${literal(prop.name)})"
				item != null -> "props.${plain}List$required<$item>(${literal(prop.name)})"
				else -> "props.${if (required.isEmpty()) "prop" else "required"}(${literal(prop.name)}, ${serializerCode(type)})"
			}
			"${identifier(prop.name)} = $read"
		} + slots.map { prop ->
			val required = if (prop.default == null) "Required" else ""
			"${identifier(prop.name)} = props.slot$required(${literal(prop.name)})"
		}
		append(arguments.joinToString(",\n\t\t", if (arguments.isEmpty()) "" else "\n\t\t", if (arguments.isEmpty()) "" else "\n\t"))
		append(")\n}\n")
	}
	return IslandCode(jvm, js)
}
