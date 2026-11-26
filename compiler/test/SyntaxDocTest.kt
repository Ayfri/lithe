package io.github.ayfri.lithe.compiler

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every `html` snippet of docs/syntax.md is a `.lithe` example: they parse without errors, except the features of phase 2 and one incomplete fragment. */
class SyntaxDocTest {
	private val syntax = listOf("docs/syntax.md", "../docs/syntax.md").map(::File).first { it.exists() }

	private val snippets = Regex("```html\\n(.*?)```", RegexOption.DOT_MATCHES_ALL).findAll(syntax.readText().replace("\r\n", "\n")).map { it.groupValues[1] }.toList()

	/** The `@submit` snippet shows one start tag. */
	private fun isFragment(snippet: String) = snippet.contains("<form @submit")

	@Test
	fun everySnippetParses() {
		assertTrue(snippets.size > 20)
		val report = snippets.filterNot(::isFragment).mapIndexedNotNull { index, snippet ->
			val errors = parse(LitheSource("src/Snippet$index.lithe", snippet)).diagnostics.map { it.toString() }
				.filterNot { it.contains("`@await` isn't possible yet") || it.contains("`@head` isn't possible yet") }
			if (errors.isEmpty()) null else errors.joinToString("\n", prefix = "$snippet\n")
		}
		assertEquals("", report.joinToString("\n"))
	}
}
