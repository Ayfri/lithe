package io.github.ayfri.lithe.compiler

/**
 * The code that moves the props of a component, an island of a page, from the server render to the browser: [jvm] writes the props a parent gave into
 * the marker of the island, [js] reads them back and renders the component with them. Both are files of the package of the component, so the types its
 * props name resolve as they do there.
 */
class IslandCode(val jvm: String, val js: String)

/** The name of the function of the generated files of the component [name], which the server and the client entry points call. */
fun islandFunction(name: String) = "litheIsland$name"

/** The types JSON holds as they are, which the client reads without a serializer, since the serialization library is most of what it would ship. */
private val PLAIN_TYPE = Regex("(?:String|Int|Double|Float|Short|Byte|Boolean)\\??")

/** A list of those, JSON holds it as an array. A nullable list is left to the serializer, since an array can't tell `null` from a missing prop. */
private val PLAIN_LIST = Regex("List\\s*<\\s*((?:String|Int|Double|Float|Short|Byte|Boolean)\\??)\\s*>")

/**
 * The generated files of an island. A prop is written with the serializer of its type, which a `@Serializable` class of the app needs the serialization
 * plugin for. A function, content or the rest prop can't be written, a parent that gives one is an error.
 */
internal fun islandCode(source: LitheSource, file: LitheFile, browser: BrowserCode): IslandCode {
	val function = islandFunction(source.componentName)
	val header = buildString {
		if (source.packageName.isNotEmpty()) append("package ").append(source.packageName.split('.').joinToString(".", transform = ::identifier)).append("\n\n")
	}
	val supported = file.props.filter { !it.rest && !isComposableType(it.type.code) && "->" !in it.type.code }
	val unsupported = file.props - supported.toSet()

	val serverImports = listOf("io.github.ayfri.lithe.IslandProps", "kotlinx.serialization.serializer").map { "import $it" } +
		file.imports.filterNot { it in browser.browserImports }.map { it.code.code }
	val jvm = buildString {
		append("@file:Suppress(\"UNUSED_IMPORT\")\n\n").append(header)
		for (line in serverImports) append(line).append('\n')
		append("\nfun $function(props: IslandProps) {\n")
		for (prop in supported) append("\tprops.prop(${literal(prop.name)}, serializer<${prop.type.code.trim()}>())\n")
		for (prop in unsupported) append("\tprops.unsupported(${literal(prop.name)})\n")
		append("}\n")
	}

	val clientImports = listOf("io.github.ayfri.lithe.IslandData", "io.github.ayfri.lithe.Ui", "kotlinx.serialization.serializer").map { "import $it" } +
		file.imports.map { it.code.code }
	val js = buildString {
		append("@file:Suppress(\"UNUSED_IMPORT\")\n\n").append(header)
		for (line in clientImports) append(line).append('\n')
		append("\ncontext(_: Ui)\nfun $function(props: IslandData) {\n")
		append("\t${identifier(source.componentName)}(")
		val arguments = supported.map { prop ->
			val type = prop.type.code.trim()
			val required = if (prop.default == null) "Required" else ""
			val item = PLAIN_LIST.matchEntire(type)?.groupValues?.get(1)
			val read = when {
				PLAIN_TYPE.matches(type) -> "props.plain$required<$type>(${literal(prop.name)})"
				item != null -> "props.plainList$required<$item>(${literal(prop.name)})"
				else -> "props.${if (required.isEmpty()) "prop" else "required"}(${literal(prop.name)}, serializer<$type>())"
			}
			"${identifier(prop.name)} = $read"
		}
		append(arguments.joinToString(",\n\t\t", if (arguments.isEmpty()) "" else "\n\t\t", if (arguments.isEmpty()) "" else "\n\t"))
		append(")\n}\n")
	}
	return IslandCode(jvm, js)
}
