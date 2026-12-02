package io.github.ayfri.lithe.intellij

import com.intellij.lang.documentation.DocumentationMarkup
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.project.ProjectManager
import com.intellij.testFramework.junit5.TestApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@TestApplication
class KotlinDocumentationTest {
	@Test
	fun theSignatureStopsAtTheBodyOrTheInitializer() {
		assertEquals("fun load(key: String): Int", signatureOf("fun load(key: String): Int { return 1 }"))
		assertEquals("val size: Int", signatureOf("val size: Int = 3"))
		assertEquals("fun <T : Comparable<T>> List<T>.top(): T", signatureOf("fun <T : Comparable<T>> List<T>.top(): T = max()"))
	}

	@Test
	fun aDefaultValueOrALambdaInTheParametersStaysInTheSignature() {
		assertEquals("fun f(a: Int = 1, b: String = \"x = y {\")", signatureOf("fun f(a: Int = 1, b: String = \"x = y {\") { }"))
		assertEquals("class Box(val size: Int = 1)", signatureOf("class Box(val size: Int = 1) { fun grow() = Unit }"))
		assertEquals("fun on(cb: () -> Unit = {})", signatureOf("fun on(cb: () -> Unit = {}) = cb()"))
	}

	@Test
	fun aDeclarationWithoutABodyIsItsFirstLine() {
		assertEquals("val name: String", signatureOf("val name: String\nval other: Int"))
	}

	private val project get() = ProjectManager.getInstance().defaultProject

	@Test
	fun aKDocLinkIsCodeAndTheBlockTagsAreSections() {
		val html = kdocHtml(project, "/**\n * Returns the number of elements matching [predicate].\n *\n * @param predicate the test,\n *   on two lines\n * @return the count\n * @sample samples.Collections.count\n */")
		assertTrue("<code>predicate</code>" in html, html)
		assertTrue(html.startsWith(DocumentationMarkup.CONTENT_START), html)
		for (part in listOf("Params:", "<code>predicate</code> - the test,", "on two lines", "Returns:", "the count", "Samples:", "<code>samples.Collections.count</code>")) {
			assertTrue(part in html, "$part in $html")
		}
	}

	@Test
	fun aCommentWithoutTagsHasNoSections() {
		assertFalse(DocumentationMarkup.SECTIONS_START in kdocHtml(project, "/** Just text. */"))
	}

	@Test
	fun aSignatureIsColoredByWhatItsNamesAre() {
		val html = runReadActionBlocking { highlightedKotlin(project, "inline fun <T> Iterable<T>.count(predicate: (T) -> Boolean): Int") }
		assertTrue(html.contains("&lt;"), html)
		val colored = Regex("<span[^>]*>([^<]*)</span>").findAll(html).map { it.groupValues[1] }.toList()
		assertTrue(colored.containsAll(listOf("inline", "fun", "count", "predicate", "Boolean", "Int", "T")), colored.toString())
	}

	/** The `@` of an annotation has the color of its name, and `prop` the one of a keyword. */
	@Test
	fun theAtOfAnAnnotationAndThePropOfLitheAreColored() {
		val html = runReadActionBlocking { highlightedKotlin(project, "prop val children: @Markup () -> Unit") }
		val colored = Regex("<span[^>]*>([^<]*)</span>").findAll(html).map { it.groupValues[1] }.toList()
		assertTrue(colored.containsAll(listOf("prop", "@", "Markup")), colored.toString())
	}
}
