package io.github.ayfri.lithe.lsp

import java.nio.file.Path
import java.util.zip.ZipFile

/** The packages every Kotlin file sees without an import. */
private val DEFAULT_PACKAGES = listOf(
	"kotlin", "kotlin.annotation", "kotlin.collections", "kotlin.comparisons", "kotlin.io", "kotlin.ranges", "kotlin.sequences", "kotlin.text", "kotlin.js",
	"kotlin.jvm",
)

private val PACKAGE = Regex("(?m)^package ([\\w.]+)")
private const val COMMENT = "/\\*\\*((?:(?!\\*/)[\\s\\S])*)\\*/\\n"
private const val HEADER = "\\b(?:fun|val|var|class|interface|object|typealias) +(?:<[^\\n]*?> +)?(?:([\\w.<>?*, ]*)\\.)?(\\w+)[^\\n{]*"

/** A public top-level declaration, with the documentation comment and the annotations above it. The standard library writes `public` on all of them. */
private val DECLARATION = Regex("(?m)^(?:$COMMENT)?(?:@[^\\n]*\\n)*(public [^\\n{=]*?$HEADER)")

/** A public member of a top-level type, indented once. */
private val MEMBER = Regex("(?m)^(?: {4}$COMMENT)?(?: {4}@[^\\n]*\\n)* {4}(public [^\\n{=]*?$HEADER)")

private val REFERENCE = Regex("\\[([\\w.]+)](?![(\\[])")

/** The types a value of a type also is, the closest first, which tells the extensions and members it takes. */
private val SUPERTYPES = mapOf(
	"String" to listOf("CharSequence", "Comparable"),
	"List" to listOf("Collection", "Iterable"),
	"MutableList" to listOf("List", "MutableCollection", "Collection", "MutableIterable", "Iterable"),
	"Set" to listOf("Collection", "Iterable"),
	"Int" to listOf("Number", "Comparable"),
	"Long" to listOf("Number", "Comparable"),
	"Float" to listOf("Number", "Comparable"),
	"Double" to listOf("Number", "Comparable"),
)

/** The receivers shown first when nothing tells the type of a value, from the most common. */
private val COMMON = listOf("Iterable", "Collection", "List", "String", "CharSequence", "Map", "Sequence", "Any", "T", "Array")

/** How many of the overloads of a name a hover shows. */
private const val OVERLOADS = 4

/** The documentation of the Kotlin standard library, read from the sources a JetBrains IDE ships in [jar]. */
class StandardLibrary(private val jar: Path) {
	/** A declaration of the name [qualified], [receiver] being the type it is an extension or a member of. */
	private class Declared(val qualified: String, val receiver: String?, val signature: String, val comment: String?)

	private class Sources(val byName: Map<String, List<Declared>>, val byReceiver: Map<String, List<Declared>>)

	/** Every top-level declaration and member, the common ones first. */
	private val sources: Sources by lazy {
		val top = HashMap<String, ArrayList<Declared>>()
		val members = HashMap<String, ArrayList<Declared>>()
		fun add(into: HashMap<String, ArrayList<Declared>>, key: String, declared: Declared) {
			val list = into.getOrPut(key, ::ArrayList)
			if (list.none { it.signature == declared.signature && it.qualified == declared.qualified }) list += declared
		}
		ZipFile(jar.toFile()).use { zip ->
			val entries = zip.entries().asSequence().filter { it.name.endsWith(".kt") }.sortedBy { !it.name.startsWith("commonMain/") }
			for (entry in entries) {
				val text = zip.getInputStream(entry).readBytes().decodeToString()
				val packageName = PACKAGE.find(text)?.groupValues?.get(1) ?: continue
				val types = ArrayList<Pair<Int, String>>()
				for (match in DECLARATION.findAll(text)) {
					val (comment, signature, receiver, name) = match.destructured
					val declared = declared("$packageName.$name", receiver.takeIf { it.isNotEmpty() }, signature, comment)
					add(top, declared.qualified, declared)
					if (declared.receiver != null) add(members, name, declared)
					if (Regex("\\b(?:class|interface|object) ").containsMatchIn(signature)) types += match.range.first to name
				}
				if (packageName !in DEFAULT_PACKAGES) continue
				for (match in MEMBER.findAll(text)) {
					val (comment, signature, receiver, name) = match.destructured
					val owner = types.lastOrNull { it.first < match.range.first }?.second
					if (owner != null && receiver.isEmpty()) add(members, name, declared("$packageName.$owner.$name", owner, signature, comment))
				}
			}
		}
		Sources(top, members)
	}

	private fun declared(qualified: String, receiver: String?, signature: String, comment: String): Declared {
		val written = header(signature).removePrefix("public ").removePrefix("actual ").removePrefix("expect ")
		return Declared(qualified, receiver?.substringBefore('<')?.removeSuffix("?"), written, comment.takeIf { it.isNotEmpty() })
	}

	/** A declaration without the expression it equals: the `=` of a default value sits in parentheses. */
	private fun header(line: String): String {
		var depth = 0
		for ((index, char) in line.withIndex()) {
			if (char == '(') depth++ else if (char == ')') depth--
			else if (char == '=' && depth == 0) return line.substring(0, index).trim()
		}
		return line.trim()
	}

	/** The Markdown about [name], qualified or simple. The declaration a call picks among overloads depends on types, so several are shown. */
	fun documentation(name: String): String? {
		val qualified = if ('.' in name) name else DEFAULT_PACKAGES.map { "$it.$name" }.firstOrNull { it in sources.byName } ?: return null
		val declared = sources.byName[qualified] ?: return null
		return markdown(declared, "`$qualified`, Kotlin standard library")
	}

	/**
	 * The Markdown about the extensions and members called [name] that a value of the type [receiver] takes. When nothing tells that type, the ones of the
	 * most common types are shown.
	 */
	fun member(receiver: String?, name: String): String? {
		val all = sources.byReceiver[name].orEmpty().filter { declared -> DEFAULT_PACKAGES.any { declared.qualified.startsWith("$it.") } }
		if (receiver == null) {
			val shown = all.sortedBy { COMMON.indexOf(it.receiver).let { rank -> if (rank < 0) COMMON.size else rank } }
			return markdown(shown, "Kotlin standard library, where the type of the value picks one").takeIf { shown.isNotEmpty() }
		}
		val accepted = listOf(receiver) + SUPERTYPES[receiver].orEmpty() + listOf("Any", "T")
		val shown = all.filter { it.receiver in accepted }.sortedBy { accepted.indexOf(it.receiver) }
		return shown.firstOrNull()?.let { markdown(shown.filter { other -> other.receiver == it.receiver }, "`${it.qualified}`, Kotlin standard library") }
	}

	private fun markdown(declared: List<Declared>, origin: String): String {
		val shown = declared.take(OVERLOADS)
		val more = declared.size - shown.size
		val signatures = "```kotlin\n${shown.joinToString("\n") { it.signature }}\n```" + if (more > 0) "\n$more more overloads" else ""
		return listOfNotNull(signatures, origin, declared.firstNotNullOfOrNull { it.comment }?.let(::kdoc)).joinToString("\n\n")
	}

	/** A KDoc comment as Markdown: its tags as a list, and its `[links]` as code. */
	private fun kdoc(comment: String): String {
		val lines = comment.lines().map { it.trim().removePrefix("*").removePrefix(" ") }
		val text = lines.filterNot { it.startsWith("@sample") }.joinToString("\n") { line ->
			if (!line.startsWith("@")) return@joinToString line
			val tag = line.substringBefore(' ').drop(1)
			val rest = line.substringAfter(' ', "")
			when (tag) {
				"param", "property" -> "- `${rest.substringBefore(' ')}`: ${rest.substringAfter(' ', "")}"
				else -> "- **$tag**: $rest"
			}
		}
		return REFERENCE.replace(text) { "`${it.groupValues[1]}`" }.trim()
	}
}
