package website.model

import kotlinx.serialization.Serializable

/**
 * A section of a page of the documentation as `/docs.json` holds it, written at build time: [prose] is its text without Markdown, [code] the content of its
 * code blocks, both searched.
 */
@Serializable
data class DocSection(val page: String, val heading: String, val href: String, val prose: String, val code: String)

/** The sections of [sections] that hold every word of [query], the ones whose heading holds them first. */
fun search(sections: List<DocSection>, query: String): List<SearchHit> {
	val words = query.lowercase().split(' ').filter { it.isNotBlank() }.take(8)
	if (words.isEmpty()) return emptyList()
	val hits = sections.mapNotNull { section ->
		val heading = section.heading.lowercase()
		val prose = section.prose.lowercase()
		val code = section.code.lowercase()
		if (!words.all { it in heading || it in prose || it in code }) return@mapNotNull null
		val score = words.sumOf { word ->
			(if (word in heading) 20 else 0) + (if (word in section.page.lowercase()) 4 else 0) + (prose.split(word).size - 1).coerceAtMost(5)
		}
		score to section
	}
	return hits.sortedByDescending { it.first }.take(8).map { (_, section) ->
		SearchHit(section.page, section.heading, section.href, excerpt(section.prose, words.first()))
	}
}

/** About 160 characters of [text] around the first [word], cut at spaces, or its first ones when only the code of the section holds the word. */
private fun excerpt(text: String, word: String): String {
	val at = text.lowercase().indexOf(word).coerceAtLeast(0)
	val start = if (at < 60) 0 else text.lastIndexOf(' ', at - 50).coerceAtLeast(0)
	val end = text.indexOf(' ', start + 160).let { if (it < 0) text.length else it }
	return (if (start > 0) "…" else "") + text.substring(start, end).trim() + if (end < text.length) "…" else ""
}
