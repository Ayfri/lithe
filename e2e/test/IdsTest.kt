package io.github.ayfri.lithe.e2e

import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.concurrent.write
import kotlin.test.Test
import kotlin.test.assertEquals

/** The label and `id` of each field in page order, or what is wrong: a repeated `id`, or a label or a hint that belongs to another field. */
internal fun Page.fields(): String? = string(
	"""(() => {
		const ids = [...document.querySelectorAll('#app [id]')].map(element => element.id);
		if (new Set(ids).size !== ids.length) return 'repeated ids: ' + ids;
		return [...document.querySelectorAll('#app label')].map(label => {
			const field = label.parentElement;
			const input = field.querySelector('input');
			const hint = input.getAttribute('aria-describedby');
			if (label.control !== input) return 'the label of ' + label.textContent + ' names another field';
			if (hint && document.getElementById(hint)?.parentElement !== field) return 'the hint of ' + label.textContent + ' is another one';
			return label.textContent + '=' + input.id;
		}).join(' ');
	})()""",
)

private const val HYDRATED = "Plain=_1 Built=_s1 Caught=_c1 After=_3 First row=_4 Second row=_5"

class IdsTest : ExampleTest("examples/features/ids") {
	/**
	 * `Boom` throws while the page hydrates, after the content of the `@try` created its field and the space after it in front of the server's fallback:
	 * all of it goes, and the fallback is built anew. Hydration writes no attribute, so the browser draws the ids of the server.
	 */
	private fun ids(test: Page.() -> Unit) = page(
		hydrationChanges = listOf("added <p>", "removed <p>", "removed #text", "removed <div>", "removed #comment", "removed #comment", "added <div>"),
		/** The server's fallback between its marks, the spaces and texts of its field included. */
		replacedNodes = listOf("#comment", "<div>", "<p>", "<label>", "<input>", "<span>", "#comment") + List(4) { "#text" },
		test = test,
	)

	@Test
	fun everyFieldKeepsItsOwnIdAsThePageChanges() = ids {
		assertEquals(HYDRATED, fields())
		eval("answer('Loaded')")
		frame()
		assertEquals(HYDRATED.replace("Built=_s1", "Loaded=_c2"), fields())
		/** `Other root` is hydrated into an empty element, where nothing the server wrote waits for an id of its own. */
		click("#show")
		assertEquals("Plain=_1 Loaded=_c2 Caught=_c1 After=_3 Shown=_c3 Other root=_c4 First row=_4 Second row=_5", fields())
		click("#add")
		assertEquals("Plain=_1 Loaded=_c2 Caught=_c1 After=_3 Shown=_c3 Other root=_c4 First row=_4 Second row=_5 Third row=_c5", fields())
	}

	/** A server page whose ids aren't the ones the browser draws, as when code it doesn't run drew some. */
	@Test
	fun hydrationRewritesTheIdsOfAServerPageThatDiffers() {
		assumeTrue(Chrome.executable != null, "No Chrome found, set CHROME to its path")
		val site = Site.of("examples/features/ids")
		quiet.write {
			Chrome.shared.page().use { page ->
				page.beforeEveryLoad("")
				site.serve({ html -> html.replace(Regex("\"_(\\d+)"), "\"_9$1").also { check(it != html) } }) { url ->
					page.navigate(url)
					assertEquals(HYDRATED, page.fields())
				}
			}
		}
	}
}
