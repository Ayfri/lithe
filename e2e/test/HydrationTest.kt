package io.github.ayfri.lithe.e2e

import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.concurrent.write
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Hydration of a page that isn't the one the client renders, as after a proxy rewrote it or when the build and the browser disagree: the DOM ends up like
 * the one of an untouched page, and keeps working. The differences stay within what the hydration docs promise to repair: an adopted element keeps the
 * attributes only the server wrote, so none of them makes an element with attributes take the place of another.
 */
class HydrationTest {
	private val differences: Map<String, (String) -> String> = mapOf(
		"an element before the list" to { it.insertBefore("<ul id=\"list\">", "<div>x</div>") },
		"an element in an element" to { it.insertBefore("</h2>", "<em>x</em>") },
		"a missing row" to { it.replaceExisting(ROW, "") },
		"an extra row" to { it.insertBefore(ROW, "<span><b title=\"value\">9</b>;</span>") },
		/** These rows are cloned from a template, whose shape the server row is brought to. */
		"an element after the others in a row" to { it.replaceExisting(ROW, "<span><b title=\"value\">1</b>;<b></b></span>") },
		"an element before the others in a row" to { it.replaceExisting(ROW, "<span><em>x</em><b title=\"value\">1</b>;</span>") },
		"a missing element in a row" to { it.replaceExisting(ROW, "<span>;</span>") },
		"other texts in a row" to { it.replaceExisting(ROW, "<span><b title=\"value\">9</b>:</span>") },
		"an empty row" to { it.replaceExisting(ROW, "<span></span>") },
		"a missing static text in a row" to { it.replaceExisting(ROW, "<span><b title=\"value\">1</b></span>") },
		"a missing value in a row" to { it.replaceExisting(ROW, "<span><b title=\"value\"></b>;</span>") },
		"a longer value in a row" to { it.replaceExisting(ROW, "<span><b title=\"value\">1 and more</b>;</span>") },
		"comments and line breaks in a row" to { it.replaceExisting(ROW, "<span>\n<!-- x --><b title=\"value\">1</b><!-- x -->;</span>") },
		"two rows that differ in their own way" to {
			it.replaceExisting(ROW, "<span><b title=\"value\">1</b>:<em>x</em></span>").replaceExisting(ROW.replace("1", "3"), "<span><b title=\"value\">3</b></span>")
		},
		"a missing static element" to { it.replaceExisting("<h2>odd</h2>", "") },
		"another text" to { it.replaceExisting("item 3", "item 9") },
		"a longer text" to { it.replaceExisting("item 3", "item 3 and more") },
		"another dynamic attribute" to { it.replaceExisting("data-item=\"1\"", "data-item=\"7\"") },
		"another tag in a branch" to { it.replaceExisting("<i id=\"state\">zero</i>", "<b id=\"state\">zero</b>") },
		"comments and line breaks between elements" to { it.replace("<li", "\n<!-- x -->\n<li") },
		"nothing in the root" to { it.replaceRoot("") },
		"only a text in the root" to { it.replaceRoot("oops") },
	)

	@Test
	fun aServerPageThatDiffersIsRepaired() {
		assumeTrue(Chrome.executable != null, "No Chrome found, set CHROME to its path")
		val site = Site.of("examples/features/flow")
		quiet.write {
			Chrome.shared.page().use { page ->
				page.beforeEveryLoad("window.__errors = []; addEventListener('error', event => __errors.push(event.message))")
				/** The root once hydrated, then after interactions that go through a branch, the keyed list and the loops. */
				fun states(difference: (String) -> String) = site.serve(difference) { url ->
					page.navigate(url)
					buildList {
						/** A control the browser creates holds its value as a property, without the attribute the server writes. */
						fun record() = add(
							page.string(
								"document.querySelector('#app').innerHTML.replace(/>\\s+</g, '><').replace(/ value=\"[^\"]*\"/g, '')" +
									" + [...document.querySelectorAll('input')].map(input => input.value)",
							).orEmpty(),
						)
						record()
						for (button in listOf("#level", "#reverse", "#add", "#remove")) page.click(button)
						record()
						add(page.string("__errors.join()").orEmpty())
					}
				}

				val expected = states { it }
				assertTrue("item 3" in expected[0])
				val failed = differences.filter { (_, difference) -> states(difference) != expected }.keys
				assertEquals(emptySet(), failed)
			}
		}
	}

	/** The page is complete before its script runs, so a user can fill a form in between. */
	@Test
	fun whatTheUserTypedBeforeHydrationIsKept() {
		assumeTrue(Chrome.executable != null, "No Chrome found, set CHROME to its path")
		val site = Site.of("examples/todo")
		quiet.write {
			Chrome.shared.page().use { page ->
				page.beforeEveryLoad(
					"""
					document.addEventListener('readystatechange', () => {
						if (document.readyState !== 'interactive') return;
						document.querySelector('#draft').value = 'Typed early';
						document.querySelector('#show-done').click();
					});
					""",
				)
				site.serve { url ->
					page.navigate(url)
					assertEquals("Typed early", page.string("document.querySelector('#draft').value"))
					assertEquals("false", page.string("String(document.querySelector('#show-done').checked)"))
					assertEquals("false", page.string("String(document.querySelector('#add').disabled)"))
					val shown = page.string("String(document.querySelectorAll('#todos li').length)")
					assertEquals(page.string("String(document.querySelectorAll('#todos li:not(.done)').length)"), shown, "done tasks are hidden")
					/** The textarea is bound to the same state. */
					assertEquals("Typed early", page.string("document.querySelector('#notes').value"))
				}
			}
		}
	}

	private companion object {
		const val ROW = "<span><b title=\"value\">1</b>;</span>"
	}

	private fun String.replaceExisting(old: String, new: String): String {
		check(old in this) { "$old isn't in the page" }
		return replaceFirst(old, new)
	}

	private fun String.insertBefore(anchor: String, html: String) = replaceExisting(anchor, html + anchor)

	private fun String.replaceRoot(content: String) = substringBefore("<main id=\"app\">") + "<main id=\"app\">$content</main>" + substringAfterLast("</main>")
}
