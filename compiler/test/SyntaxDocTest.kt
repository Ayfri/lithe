package io.github.ayfri.lithe.compiler

import io.github.ayfri.lithe.compiler.editor.Block
import io.github.ayfri.lithe.compiler.editor.Directive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every `html` snippet of the website docs is a `.lithe` example: each compiles without errors or warnings, except incomplete fragments. The `kotlin`
 * snippets of the docs are the `.kt` files of the examples, which give them their `const val`s and states.
 */
class SyntaxDocTest {
	private val root = listOf(DOCS, "../$DOCS").map(::File).first { it.isDirectory }
	private val pages = root.walk().filter { it.extension == "md" }.sorted().toList()

	/** A fence may name its file after its language, like `kotlin Breakpoints.kt`. */
	private fun fences(language: String) = pages.flatMap { page ->
		Regex("```$language(?: [^\\n]*)?\\n(.*?)```", RegexOption.DOT_MATCHES_ALL).findAll(page.readText().replace("\r\n", "\n")).map { page.name to it.groupValues[1] }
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

	/** The hover of each `@` block and directive shows an example that compiles and links to a heading of these docs, the slug of its title. */
	@Test
	fun theBlocksShowAnExampleThatCompilesAndLinkToTheirSection() {
		val documented = Block.entries.map { it.name to it.markdown } + Directive.entries.map { it.word to it.markdown }
		val report = documented.flatMap { (name, markdown) ->
			val example = Regex("```html\\n(.*?)\\n```", RegexOption.DOT_MATCHES_ALL).find(markdown)!!.groupValues[1]
			val problems = compile(LitheSource("src/Example.lithe", example), options).diagnostics.map { "$name: $it" }
			val (page, anchor) = LINK.find(markdown)!!.destructured
			/** The address of a page is the name of its file in kebab case: `components/control-flow` is `components/controlFlow.md`. */
			val path = page.replace(Regex("-([a-z])")) { it.groupValues[1].uppercase() }
			val headings = root.resolve("$path.md").takeIf { it.isFile }?.readLines().orEmpty().filter { it.startsWith("#") }
				.map { it.trimStart('#').trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-') }
			problems + listOfNotNull("$name: no heading #$anchor at /docs/$page ($path.md)".takeIf { anchor !in headings || page != page.lowercase() })
		}
		assertEquals("", report.joinToString("\n"))
	}

	private companion object {
		val LINK = Regex("\\(https://lithe\\.ayfri\\.com/docs/([\\w/-]+)#([\\w-]+)\\)")
		const val DOCS = "examples/website/site/src/jsMain/resources/markdown/docs"
		val NAMED = Regex("^<!-- ([\\w/]+\\.lithe) -->")
		val CONST_VAL = Regex("\\bconst\\s+val\\s+([A-Za-z_]\\w*)")
	}
}
