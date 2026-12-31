package io.github.ayfri.lithe.e2e

import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals

class HeadTest : ExampleTest("examples/features/head") {
	/** What the head says, in a fixed order since the order of its elements has no meaning. */
	private fun Page.head() = string(
		"""
		[...document.head.querySelectorAll('title, meta[name], meta[property], link[rel=canonical], script[type="application/ld+json"]')]
			.filter(element => element.getAttribute('name') !== 'viewport' && element.getAttribute('property') !== 'article:tag')
			.map(element => element.localName === 'title' ? 'title=' + element.textContent
				: element.localName === 'meta' ? (element.getAttribute('name') ?? element.getAttribute('property')) + '=' + element.content
				: element.localName)
			.sort().join(' | ')
		""",
	)

	@Test
	fun theLatestBlockSetsEachElementAndGivesItBackWhenItLeaves() = page {
		val server = "author=Section | description=Counted 0 times | link | robots=all | script | title=Count 0"
		assertEquals(server, head())
		assertEquals("Count 0", string("document.title"))
		/** The server elements without a key are taken over, so a script doesn't run twice. */
		assertEquals("true", string("String(__head.filter(element => element.localName === 'script').every(element => element.isConnected))"))
		val elements = "document.head.children.length"
		val initial = string("String($elements)")

		click("#count")
		assertEquals("author=Section | description=Counted 1 times | link | robots=noindex | script | title=Count 1", head())
		click("#details")
		assertEquals(
			"author=Section | description=Counted 1 times | link | og:title=Details | robots=noindex | script | title=Details of 1",
			head(),
		)
		assertEquals("Details of 1", string("document.title"))
		/** The block underneath keeps following the state, out of sight. */
		click("#count")
		assertEquals("author=Section | description=Counted 2 times | link | og:title=Details | robots=all | script | title=Details of 2", head())
		click("#details")
		assertEquals("author=Section | description=Counted 2 times | link | robots=all | script | title=Count 2", head())
		repeat(3) {
			click("#details")
			click("#details")
		}
		assertEquals(initial, string("String($elements)"))
	}

	/** Hydration takes over every server element of a repeated key, so none comes back once no block sets it. */
	@Test
	fun repeatedElementsLeaveWithTheirBlocks() = page {
		fun tags() = string("[...document.head.querySelectorAll('meta[property=\"article:tag\"]')].map(element => element.content).join(' | ')")
		assertEquals("b 1 | b 2", tags())
		click("#tags")
		assertEquals("", tags())
		click("#tags")
		assertEquals("b 1 | b 2", tags())
	}

	@Test
	fun theBuiltPageHasOneElementPerKey() {
		val html = Site.of("examples/features/head").dist.resolve("index.html").readText()
		val head = html.substringBefore("</head>")
		for (once in listOf("<title>", "name=\"description\"", "name=\"author\"", "rel=\"canonical\"")) {
			assertEquals(1, head.split(once).size - 1, "$once in\n$head")
		}
		assertEquals(true, "<title>Count 0</title>" in head && "content=\"Section\"" in head && "content=\"all\"" in head, head)
	}
}
