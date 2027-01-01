package website.api

import website.model.DocPage
import website.model.DocSection
import website.model.FigureTable
import website.model.Figures
import website.model.Setup
import website.model.Tip
import website.model.docPages

/**
 * The Markdown of the documentation, which the server has among its resources, read once and cut into the sections under its headings. The anchors
 * follow the ones the pages give their headings, so a hit links to its section.
 */
object Documentation {
	/** A section: [prose] is its text without Markdown, [code] the content of its code blocks, both searched. */
	class Section(val page: DocPage, val heading: String, val anchor: String, val prose: String, val code: String) {
		val href = page.href + if (anchor.isEmpty()) "" else "#$anchor"
	}

	private fun markdown(page: DocPage): String =
		Documentation::class.java.getResource("/docs/${page.file}")?.readText()?.replace("\r\n", "\n") ?: error("`docs/${page.file}` isn't in the server.")

	/** Above [sections] and [figures], which read them while the object initializes. */
	private val link = Regex("""!?\[([^\]]*)]\([^)]*\)""")
	private val marks = Regex("""[`*]|^\s*[-+]\s+|^\s*\d+\.\s+|^\s*>\s?""")
	private val spaces = Regex("""\s+""")
	private val sentence = Regex("""(?<=[.!?])\s+""")

	val sections: List<Section> = docPages.flatMap(::sectionsOf)

	val figures: Figures = figuresOf(markdown(docPages.first { it.path == "reference/performance" }))

	/** The sections of the pages about components that have a heading of their own and enough prose, each cut to about a sentence or two. */
	val tips: List<Tip> = sections.filter { it.page.group == "Components" && it.anchor.isNotEmpty() && it.prose.length > 120 }.map { section ->
		val text = sentence.split(section.prose).fold("") { text, next -> if (text.length > 200) text else "$text $next".trim() }
		Tip(section.page.title, section.heading, section.href, text)
	}

	/** What the search of the site reads, `/docs.json`. */
	val index: List<DocSection> = sections.map { DocSection(it.page.title, it.heading, it.href, it.prose, it.code) }

	private fun sectionsOf(page: DocPage): List<Section> {
		val sections = ArrayList<Section>()
		val anchors = HashSet<String>()
		var heading = page.title
		var anchor = ""
		val prose = StringBuilder()
		val code = StringBuilder()
		var fenced = false
		fun close() {
			if (prose.isNotBlank() || code.isNotBlank()) sections += Section(page, heading, anchor, prose.replace(spaces, " ").trim(), code.toString().trim())
			prose.clear()
			code.clear()
		}
		for (line in markdown(page).lines()) {
			when {
				line.startsWith("{{{") -> {}
				line.startsWith("```") -> fenced = !fenced
				fenced -> code.appendLine(line)
				line.startsWith("#") -> {
					close()
					heading = plain(line.trimStart('#').trim())
					/** Kobweb numbers a repeated anchor from 2, like `-2` for the second `Examples`. */
					val base = anchorOf(heading)
					anchor = if (base !in anchors) base else generateSequence(2) { it + 1 }.map { "$base-$it" }.first { it !in anchors }
					anchors += anchor
					if (line.startsWith("# ")) anchor = ""
				}
				line.startsWith("|") -> if (!line.contains("---")) prose.append(plain(line.replace('|', ' '))).append(' ')
				else -> prose.append(plain(line)).append(' ')
			}
		}
		close()
		return sections
	}

	/** The anchor of a heading, as the site writes it: lowercase, only letters, digits, `-` and `_`, spaces turned to `-`. */
	fun anchorOf(heading: String) = heading.lowercase().filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }.replace(' ', '-')

	/** The text of a line of Markdown: links keep their label, and emphasis, code, quote and list marks go. */
	fun plain(line: String) = link.replace(line) { it.groupValues[1] }.replace(marks, "").replace(spaces, " ").trim()

	private fun figuresOf(markdown: String): Figures {
		val lines = markdown.lines()
		val paragraphs = lines.drop(1).joinToString("\n").trim().split("\n\n")
		/** The list under the first paragraph, one `- **sections**: machine and versions` for each group of figures. */
		val setups = paragraphs[1].split("\n- ").map { item ->
			val (sections, text) = plain(item.replace('\n', ' ').removePrefix("- ")).split(": ", limit = 2)
			Setup(sections, text)
		}
		val tables = ArrayList<FigureTable>()
		var section = ""
		var index = 0
		while (index < lines.size) {
			val line = lines[index]
			if (line.startsWith("#")) section = line.trimStart('#').trim()
			if (line.startsWith("|") && lines.getOrNull(index + 1)?.startsWith("|-") == true) {
				val rows = lines.drop(index + 2).takeWhile { it.startsWith("|") }.map(::cells)
				tables += FigureTable(section, cells(line), rows)
				index += rows.size + 2
			} else index++
		}
		return Figures(plain(paragraphs[0].replace('\n', ' ')), setups, tables)
	}

	private fun cells(row: String) = row.trim().removePrefix("|").removeSuffix("|").split('|').map { plain(it.trim()) }
}
