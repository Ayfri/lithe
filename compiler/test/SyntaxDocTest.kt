package io.github.ayfri.lithe.compiler

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every `html` snippet of the website docs is a `.lithe` example: each compiles without errors or warnings, except incomplete fragments. The `kotlin`
 * snippets of the docs are the `.kt` files of the examples, which give them their `const val`s and states.
 */
class SyntaxDocTest {
	private val pages = listOf(DOCS, "../$DOCS").map(::File).first { it.isDirectory }.walk().filter { it.extension == "md" }.sorted().toList()

	private fun fences(language: String) = pages.flatMap { page ->
		Regex("```$language\\n(.*?)```", RegexOption.DOT_MATCHES_ALL).findAll(page.readText().replace("\r\n", "\n")).map { page.name to it.groupValues[1] }
	}

	private val snippets = fences("html")
	private val kotlin = fences("kotlin").map { it.second }

	/** The `@submit` snippet shows one start tag, and a page template is the `index.html` of a site. */
	private fun isFragment(snippet: String) = snippet.contains("<form @submit") || snippet.trimStart().startsWith("<!doctype", ignoreCase = true)

	/** A snippet that starts with a `<!-- path.lithe -->` comment is a component the other snippets can import. */
	private val named = snippets.mapNotNull { (_, snippet) -> NAMED.find(snippet)?.let { LitheSource("src/${it.groupValues[1]}", snippet) } }

	private val options = CompileOptions(
		constants = kotlin.flatMapTo(HashSet()) { code -> CONST_VAL.findAll(code).map { it.groupValues[1] } },
		states = kotlin.fold(StateDeclarations()) { found, code -> found + stateDeclarations(code) },
		components = componentIndex(named),
	)

	@Test
	fun everySnippetCompiles() {
		assertTrue(snippets.size > 40)
		val report = snippets.filterNot { isFragment(it.second) }.mapIndexedNotNull { index, (page, snippet) ->
			val source = named.firstOrNull { it.content == snippet } ?: LitheSource("src/Snippet$index.lithe", snippet)
			val problems = compile(source, options).diagnostics.map { it.toString() }
			if (problems.isEmpty()) null else problems.joinToString("\n", prefix = "$page:\n$snippet\n")
		}
		assertEquals("", report.joinToString("\n"))
	}

	private companion object {
		const val DOCS = "examples/website/site/src/jsMain/resources/markdown/docs"
		val NAMED = Regex("^<!-- ([\\w/]+\\.lithe) -->")
		val CONST_VAL = Regex("\\bconst\\s+val\\s+([A-Za-z_]\\w*)")
	}
}
