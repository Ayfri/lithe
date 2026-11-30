package io.github.ayfri.lithe.compiler

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KobwebPageTest {
	private fun page(path: String) = kobwebPage(LitheSource(path, ""), "demo")

	@Test
	fun aFileOfThePagesPackageIsAPageNamedAfterIt() {
		val page = page("src/demo/pages/Docs.lithe")!!
		assertEquals("Docs.kt", page.fileName)
		for (expected in listOf("package demo.pages\n", "@Page\n@Composable\nfun DocsPage() {\n\tLithe { Docs() }\n}", "import io.github.ayfri.lithe.compose.Lithe")) {
			assertContains(page.code, expected)
		}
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
}
