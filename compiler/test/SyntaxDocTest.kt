package io.github.ayfri.lithe.compiler

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every `html` snippet of docs/syntax.md is a `.lithe` example: they parse without errors, except one incomplete fragment. */
class SyntaxDocTest {
	private val syntax = listOf("docs/syntax.md", "../docs/syntax.md").map(::File).first { it.exists() }

	private val snippets = Regex("```html\\n(.*?)```", RegexOption.DOT_MATCHES_ALL).findAll(syntax.readText().replace("\r\n", "\n")).map { it.groupValues[1] }.toList()

	/** The `@submit` snippet shows one start tag. */
	private fun isFragment(snippet: String) = snippet.contains("<form @submit")

	/** A snippet that starts with a `<!-- path.lithe -->` comment is a component the other snippets can import. */
	private val components = componentIndex(snippets.mapNotNull { snippet ->
		NAMED.find(snippet)?.let { LitheSource("src/${it.groupValues[1]}", snippet) }
	})

	@Test
	fun everySnippetParses() {
		assertTrue(snippets.size > 20)
		val report = snippets.filterNot(::isFragment).mapIndexedNotNull { index, snippet ->
			val errors = parse(LitheSource("src/Snippet$index.lithe", snippet), components = components).diagnostics.map { it.toString() }
			if (errors.isEmpty()) null else errors.joinToString("\n", prefix = "$snippet\n")
		}
		assertEquals("", report.joinToString("\n"))
	}

	private companion object {
		val NAMED = Regex("^<!-- ([\\w/]+\\.lithe) -->")
	}
}
