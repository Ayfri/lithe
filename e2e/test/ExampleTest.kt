package io.github.ayfri.lithe.e2e

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.concurrent.write
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * Installed before the page runs. At `interactive` the document is parsed and the module has not run yet, so the nodes of `#app` recorded there are the
 * server's, and every change a mutation observer sees afterwards comes from hydration or from the page's own code.
 */
private const val HARNESS = """
window.__errors = [];
/* An event older than the page's code, which a test dispatches once it is hydrated, like a click the browser delivers late. */
window.__early = new MouseEvent('auxclick', { bubbles: true });
addEventListener('error', event => __errors.push(event.message));
addEventListener('unhandledrejection', event => __errors.push(String(event.reason)));
const consoleError = console.error;
console.error = (...args) => { __errors.push(args.join(' ')); consoleError(...args) };
document.addEventListener('readystatechange', () => {
	if (document.readyState !== 'interactive') return;
	window.__head = [...document.head.children];
	const root = document.getElementById('app');
	const nodes = [];
	const walk = node => { for (const child of node.childNodes) { nodes.push(child); walk(child) } };
	walk(root);
	window.__nodes = nodes;
	window.__text = root.textContent;
	const describe = node => node.nodeType === 1 ? '<' + node.localName + '>' : node.nodeName;
	const changes = [];
	const record = records => {
		for (const record of records) {
			if (record.type === 'attributes') {
				const value = record.target.getAttribute(record.attributeName);
				if (value !== record.oldValue) changes.push(describe(record.target) + ' ' + record.attributeName + '=' + value);
			}
			/* Splitting a text the parser merged adds a text node, any other change of children means the server DOM was not adopted. */
			for (const node of record.addedNodes ?? []) if (node.nodeType !== 3) changes.push('added ' + describe(node));
			for (const node of record.removedNodes ?? []) changes.push('removed ' + describe(node));
		}
	};
	const observer = new MutationObserver(record);
	observer.observe(root, { subtree: true, childList: true, attributes: true, attributeOldValue: true });
	window.__hydration = () => {
		record(observer.takeRecords());
		observer.disconnect();
		return {
			changes,
			detached: __nodes.filter(node => !node.isConnected).map(describe),
			text: root.textContent === __text ? '' : root.textContent,
		};
	};
});
"""

/**
 * One example of `examples/`: builds it, compares the generated page and stylesheet with the files in `goldens/`, then runs [test] on the page in headless
 * Chrome after checking that hydration adopted the server DOM. An example that is not [styled] must not generate a stylesheet at all, and only an [inert]
 * one, where nothing can change, ships no client.
 * [hydrationChanges] are the changes the page's own code makes while it hydrates, [replacedNodes] the server nodes it removes, and [hydratedText] the
 * text of the page when that code changes it. A null one depends on the window or the browser, for the test to check.
 */
abstract class ExampleTest(private val module: String, private val styled: Boolean = false, private val inert: Boolean = false) {
	private val name = module.substringAfterLast('/')

	protected fun page(
		hydrationChanges: List<String>? = emptyList(),
		hydratedText: String? = "",
		replacedNodes: List<String> = emptyList(),
		test: Page.() -> Unit,
	) {
		val site = Site.of(module)
		val index = site.dist.resolve("index.html").readText()
		val css = site.dist.resolve("app.css")
		assertEquals(styled, css.exists(), "app.css is generated for styled examples only")
		assertEquals(styled, "app.css" in index, "the page links a stylesheet in styled examples only")
		assertEquals(!inert, site.dist.resolve("app.mjs").exists(), "app.mjs is built for pages that can change only")
		assertEquals(!inert, "app.mjs" in index, "the page loads a client only when it can change")
		val outputs = listOfNotNull("$name.html" to appContent(index), if (styled) "$name.css" to css.readText() else null)
		golden(outputs)

		assumeTrue(Chrome.executable != null, "No Chrome found, set CHROME to its path")
		quiet.write { browse(site, hydrationChanges, hydratedText, replacedNodes, test) }
	}

	private fun browse(site: Site, hydrationChanges: List<String>?, hydratedText: String?, replacedNodes: List<String>, test: Page.() -> Unit) = site.serve { url ->
		Chrome.shared.page().use { page ->
			page.beforeEveryLoad(HARNESS)
			page.navigate(url)
			val hydration = page.eval("__hydration()") as kotlinx.serialization.json.JsonObject
			fun list(key: String) = (hydration.getValue(key) as JsonArray).map { it.jsonPrimitive.content }
			if (hydrationChanges != null) assertEquals(hydrationChanges.sorted(), list("changes").sorted(), "hydration changed the server DOM")
			assertEquals(replacedNodes.sorted(), list("detached").sorted(), "hydration dropped server nodes")
			if (hydratedText != null) assertEquals(hydratedText, hydration.getValue("text").jsonPrimitive.content, "hydration changed the text of the page")
			page.test()
			assertEquals(emptyList(), (page.eval("__errors") as JsonArray).map { it.jsonPrimitive.content }, "the page reported errors")
			Metrics.record(name, site, page, url)
		}
	}

	/** What the server rendered into `#app`. */
	private fun appContent(html: String) = html.substringAfter("<main id=\"app\">").substringBeforeLast("</main>")

	/** Compares each output with its golden file. Missing ones, or all of them with `UPDATE_GOLDENS` set, are written so they can be reviewed. */
	private fun golden(outputs: List<Pair<String, String>>) {
		val goldens = outputs.map { (file, actual) -> project.resolve("e2e/goldens/$file") to actual }
		val update = System.getenv("UPDATE_GOLDENS") != null
		val missing = goldens.filter { update || !it.first.exists() }
		for ((golden, actual) in missing) {
			golden.parent.createDirectories()
			golden.writeText(actual)
		}
		if (missing.isNotEmpty() && !update) fail("${missing.joinToString { it.first.toString() }} did not exist, review them and run the tests again")
		for ((golden, actual) in goldens) assertEquals(golden.readText(), actual, "$golden differs, set UPDATE_GOLDENS to write the new output")
	}
}
