package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KobwebPageTest {
	private fun page(path: String, text: String = "") = kobwebPage(LitheSource(path, text), "demo")

	@Test
	fun aFileOfThePagesPackageIsAPageNamedAfterIt() {
		val page = page("src/demo/pages/Docs.lithe")!!
		assertEquals("Docs.kt", page.fileName)
		for (expected in listOf("package demo.pages\n", "@Page\n@Composable\nfun DocsPage() {\n\tLithePage { Docs() }\n}", "import io.github.ayfri.lithe.kobweb.LithePage")) {
			assertContains(page.code, expected)
		}
		assertFalse("Layout" in page.code)
	}

	@Test
	fun aFileInAFolderOfPagesKeepsItsPackage() {
		val page = page("src/demo/pages/blog/Welcome.lithe")!!
		assertEquals("Welcome.kt", page.fileName)
		assertContains(page.code, "package demo.pages.blog\n")
	}

	@Test
	fun anyOtherFileIsAComponent() {
		for (path in listOf("src/demo/components/Counter.lithe", "src/demo/Pages.lithe", "src/other/pages/Docs.lithe", "src/demo/pagesque/Docs.lithe", "src/Docs.lithe")) {
			assertNull(page(path), path)
		}
	}

	@Test
	fun theOptionsOfThePageGoToItsAnnotationsAndItsMount() {
		val page = page("src/demo/pages/Docs.lithe", "<page prerender={false} route=\"/guide\" layout=\".components.layouts.PageLayout\" />\n<h1>Docs</h1>")!!
		assertContains(page.code, "@Page(\"/guide\")\n@Layout(\".components.layouts.PageLayout\")\n@Composable\nfun DocsPage() {\n\tLithePage(prerender = false) { Docs() }\n}")
		assertContains(page.code, "import com.varabyte.kobweb.core.layout.Layout\nimport io.github.ayfri.lithe.kobweb.LithePage\n")
		assertContains(page("src/demo/pages/Docs.lithe", "<page prerender />")!!.code, "LithePage(prerender = true) {")
	}

	@Test
	fun pageTakesWrittenOptionsAtTheTopLevelOnce() {
		val options = LitheSource("src/demo/pages/Docs.lithe", "<page prerender={false} route=\"/a\" />\n<p>x</p>").page!!
		assertEquals(PageOptions(false, "/a", null, options.span), options)
		for (invalid in listOf(
			"<page prerender={flag} />", "<page title=\"a\" />", "<page route={path} />", "<div><page /></div>", "<page /><page />", "<page></page>",
		)) {
			val source = LitheSource("src/demo/pages/Docs.lithe", invalid)
			assertTrue(compile(source).diagnostics.any { !it.warning }, invalid)
		}
		/** It writes nothing in the markup. */
		assertFalse("page" in compile(LitheSource("src/demo/pages/Docs.lithe", "<page />\n<p>x</p>")).component!!.js.substringAfter("fun Docs"))
	}

	@Test
	fun aComponentWithoutRequiredPropsIsAComposableToo() {
		val composable = kobwebComposable(LitheSource("src/demo/components/Counter.lithe", "<script kotlin>\nprop val start: Int = 0\n</script>\n<p>{start}</p>"))!!
		assertEquals("Counter.composable.kt", composable.fileName)
		assertContains(composable.code, "package demo.components\n")
		assertContains(composable.code, "@Composable\nfun Counter(attrs: (AttrsScope<HTMLDivElement>.() -> Unit)? = null) {\n\tLithe(attrs) { Counter(start = null) }\n}")
		assertContains(kobwebComposable(LitheSource("src/demo/Plain.lithe", "<p>x</p>"))!!.code, "Lithe(attrs) { Plain() }")
		assertNull(kobwebComposable(LitheSource("src/demo/components/Card.lithe", "<script kotlin>\nprop val title: String\n</script>\n<p>{title}</p>")))
		assertFalse("package" in kobwebComposable(LitheSource("src/Root.lithe", "<p>x</p>"))!!.code)
	}
}
