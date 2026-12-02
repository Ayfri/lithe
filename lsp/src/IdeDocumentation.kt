package io.github.ayfri.lithe.lsp

import io.github.ayfri.lithe.compiler.editor.Baseline
import io.github.ayfri.lithe.compiler.editor.CssKind
import io.github.ayfri.lithe.compiler.editor.WebDoc
import io.github.ayfri.lithe.compiler.editor.WebDocumentation
import io.github.ayfri.lithe.compiler.editor.markdown
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.isDirectory

private const val FOLDER = "com/intellij/documentation/mdn/"
private const val MDN = "https://developer.mozilla.org/docs"
/** The first letters of the files of the browser API, each holding the names up to the next one. */
private val WEB_API_PARTS = listOf("a", "e", "l", "r", "u")

private val LINK = Regex("<a\\s[^>]*href=\"([^\"]*)\"[^>]*>([\\s\\S]*?)</a>")
private val BLOCK_END = Regex("</(?:p|li|dd|dt|ul|ol|dl|div|h\\d)>|<br\\s*/?>")
private val ITEM = Regex("<li[^>]*>")
private val TAG = Regex("<[^>]+>")
private val ENTITY = Regex("&(#x?[0-9a-fA-F]+|\\w+);")
private val ENTITIES = mapOf("lt" to "<", "gt" to ">", "amp" to "&", "quot" to "\"", "apos" to "'", "nbsp" to " ")

/** The HTML of the documentation as Markdown: code, emphasis, links and paragraphs. */
internal fun markdown(html: String): String {
	val marked = html
		.replace(Regex("</?code[^>]*>"), "`")
		.replace(Regex("</?(?:strong|b)>"), "**")
		.replace(Regex("</?(?:em|i)>"), "*")
		.replace(ITEM, "\n- ")
		.replace(BLOCK_END, "\n\n")
	val linked = LINK.replace(marked) { match ->
		val (target, text) = match.destructured
		/** A link to a part of the same page leads nowhere from a hover. */
		if (target.startsWith('#')) text else "[$text](${target.replace("\$MDN_URL\$", MDN)})"
	}
	val decoded = ENTITY.replace(TAG.replace(linked, "")) { match ->
		val name = match.groupValues[1]
		if (!name.startsWith('#')) ENTITIES[name] ?: match.value
		else {
			val code = if (name.startsWith("#x")) name.drop(2).toInt(16) else name.drop(1).toInt()
			String(Character.toChars(code))
		}
	}
	/** Outside code, Markdown reads `<tag>` as HTML and shows nothing of it. Every other part between backticks is code. */
	val escaped = decoded.split('`').mapIndexed { index, part -> if (index % 2 == 0) part.replace("<", "\\<") else part }.joinToString("`")
	return escaped.replace(Regex("[ \\t]*\\n[ \\t]*"), "\n").replace(Regex("\\n{3,}"), "\n\n").replace(Regex("\\*\\*`([^`]*)`\\*\\*"), "`$1`").trim()
}

/**
 * The documentation a JetBrains IDE ships, the one its own editors show: MDN content (CC-BY-SA 2.5) for HTML, SVG, CSS and DOM events, and the sources
 * of the Kotlin standard library. It is read from the installation of the IDE and never copied.
 */
class IdeDocumentation private constructor(private val jar: Path, private val library: StandardLibrary?) : WebDocumentation {
	private val files = HashMap<String, JsonObject>()

	override val origin = if (library == null) "$jar, without the Kotlin standard library" else "$jar and the sources of the Kotlin standard library"

	override fun library(name: String): String? {
		if (!name.startsWith("web.")) return library?.documentation(name)
		/** A function of the page, such as `queueMicrotask`, is documented as a method of its window. */
		val simple = name.substringAfterLast('.')
		val found = browser(simple) ?: browser("Window.$simple") ?: return null
		return found.markdown("`$simple`, browser API")
	}

	override fun member(receiver: String?, name: String): String? =
		if (receiver != null && browser(receiver) != null) browserMember(receiver, name) else library?.member(receiver, name)

	override fun browserMember(receiver: String, name: String) =
		browserTypes(receiver).firstNotNullOfOrNull { type -> browser("$type.$name")?.markdown("`$type.$name`, browser API") }

	override fun members(receiver: String) = library?.members(receiver).orEmpty()

	/** The documentation of a browser interface, or of `Interface.member`. The files split the names by their first letter. */
	private fun browser(name: String): WebDoc? {
		val key = name.lowercase()
		/** An inherited member is listed under the interface that declares it. */
		val target = file("WebApi-index")[key]?.jsonPrimitive?.contentOrNull ?: key
		val part = WEB_API_PARTS.lastOrNull { it <= target.take(1) } ?: return null
		return doc(file("WebApi-$part").child("symbols")?.child(target))
	}

	private fun file(name: String) = files.getOrPut(name) {
		ZipFile(jar.toFile()).use { zip ->
			val entry = zip.getEntry("$FOLDER$name.json") ?: return@getOrPut JsonObject(emptyMap())
			PROTOCOL.parseToJsonElement(zip.getInputStream(entry).readBytes().decodeToString()).jsonObject
		}
	}

	private fun JsonObject.child(key: String) = this[key] as? JsonObject

	private fun doc(entry: JsonObject?): WebDoc? {
		val html = entry?.get("doc")?.jsonPrimitive?.contentOrNull ?: return null
		val baseline = entry.child("baseline")?.let { baseline ->
			val since = baseline["lowDate"]?.jsonPrimitive?.contentOrNull
			Baseline(since, baseline["highDate"]?.jsonPrimitive?.contentOrNull)
		}
		val status = (entry["status"] as? JsonArray)?.map { it.jsonPrimitive.contentOrNull }.orEmpty()
		val url = entry["url"]?.jsonPrimitive?.contentOrNull?.replace("\$MDN_URL\$", MDN)
		return WebDoc(markdown(html), url, baseline, "Deprecated" in status)
	}

	private fun tag(name: String) = file("Html").child("tags")?.child(name) ?: file("Svg").child("tags")?.child(name)

	override fun element(tag: String) = doc(tag(tag))

	override fun attribute(tag: String?, name: String) = doc(
		tag?.let { tag(it)?.child("attrs")?.child(name) } ?: file("Html").child("attrs")?.child(name) ?: file("Svg").child("attrs")?.child(name),
	)

	override fun event(name: String) = doc(file("DomEvents").child("events")?.child(name))

	private fun section(kind: CssKind) = file("Css").child(
		when (kind) {
			CssKind.Property -> "properties"
			CssKind.AtRule -> "atRules"
			CssKind.PseudoClass -> "pseudoClasses"
			CssKind.PseudoElement -> "pseudoElements"
			CssKind.Function -> "functions"
		},
	)

	override fun css(kind: CssKind, name: String) = doc(section(kind)?.child(name))

	override fun cssNames(kind: CssKind): Collection<String> = section(kind)?.keys.orEmpty()

	companion object {
		/** The documentation of the IDE installed at [home], or null when it ships none. */
		fun of(home: Path): IdeDocumentation? {
			val libraries = home.resolve("plugins/xml-plugin/lib")
			if (!libraries.isDirectory()) return null
			val jar = Files.walk(libraries).use { files ->
				files.filter { it.extension == "jar" }.toList().firstOrNull { jar -> ZipFile(jar.toFile()).use { it.getEntry("${FOLDER}Html.json") != null } }
			}
			val sources = home.resolve("plugins/Kotlin/kotlinc/lib/kotlin-stdlib-sources.jar")
			return jar?.let { IdeDocumentation(it, if (sources.exists()) StandardLibrary(sources) else null) }
		}

		/** The IDE that started this process, whose launcher sits in the `bin` folder of its installation. */
		fun ofParentProcess(): IdeDocumentation? = generateSequence(ProcessHandle.current().parent().orElse(null)) { it.parent().orElse(null) }
			.mapNotNull { it.info().command().orElse(null)?.let(Path::of)?.parent?.parent }
			.firstNotNullOfOrNull(::of)
	}
}
