package io.github.ayfri.lithe.e2e

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.nio.file.Path
import java.util.Locale
import kotlin.concurrent.write
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/** `LITHE_BENCH_WARMUP` and `LITHE_BENCH_SAMPLES` lower them for a page where one run takes seconds, like Compose. */
private val WARMUP = System.getenv("LITHE_BENCH_WARMUP")?.toInt() ?: 5
private val SAMPLES = System.getenv("LITHE_BENCH_SAMPLES")?.toInt() ?: 20

/** The samples of the operations on 10,000 rows. */
private val SAMPLES_OF_10K = maxOf(3, SAMPLES / 2)

/** What the browser gets to answer a command, and the time a page runs the samples of an operation before the test asks again, within it. */
private const val ANSWER_SECONDS = 120L
private const val CHUNK_MILLIS = 60_000

/** One operation on the table: [setup] brings the page to its start state, then [action] is timed. */
private class Operation(val name: String, val setup: String, val action: String, val samples: Int = SAMPLES)

private fun click(id: String) = "document.querySelector('#$id').click()"

/** Clicks the label of a row that isn't the selected one. */
private const val SELECT = "document.querySelectorAll('#rows .label')[window.pick = ((window.pick ?? 0) + 7) % 1000].click()"

private const val REMOVE = "document.querySelectorAll('#rows .remove')[4].click()"

private val CREATE = click("create1k")
private val CLEAR = click("clear")

private val OPERATIONS = listOf(
	Operation("create 1k", CLEAR, CREATE),
	Operation("replace 1k", CREATE, CREATE),
	Operation("update every 10th of 1k", CREATE, click("update")),
	Operation("select a row of 1k", CREATE, SELECT),
	Operation("swap 2 rows of 1k", CREATE, click("swap")),
	Operation("last row first, 1k", CREATE, click("rotate")),
	Operation("reverse 1k", CREATE, click("reverse")),
	Operation("remove a row of 1k", CREATE, REMOVE),
	Operation("append 1k to 1k", "$CLEAR; $CREATE", click("append")),
	Operation("clear 1k", CREATE, CLEAR),
	Operation("create 10k", CLEAR, click("create10k"), SAMPLES_OF_10K),
	Operation("select a row of 10k", click("create10k"), SELECT, SAMPLES_OF_10K),
	Operation("clear 10k", click("create10k"), CLEAR, SAMPLES_OF_10K),
)

/** Operations whose [setup] only runs once, before the first sample. */
private val STEADY = setOf("update every 10th of 1k", "select a row of 1k", "swap 2 rows of 1k", "last row first, 1k", "reverse 1k", "select a row of 10k")

private val GRAPHS = listOf("deep", "broad", "diamond", "triangle", "mux", "repeated", "unstable", "avoidable", "fanout", "wide")

/** Counts the DOM writes of one operation, installed on a page of its own so that the timed pages run untouched. */
private const val COUNTERS = """
window.__counts = {};
for (const name of ['insertBefore', 'moveBefore', 'appendChild','removeChild', 'replaceChildren', 'remove']) {
	for (const prototype of [Node.prototype, Element.prototype, CharacterData.prototype]) {
		if (!Object.hasOwn(prototype, name)) continue;
		const original = prototype[name];
		prototype[name] = function (...args) {
			window.__counts[name] = (window.__counts[name] ?? 0) + 1;
			return original.apply(this, args);
		};
	}
}
"""

/** Ends a timed operation once the microtasks it queued ran, which is where the page applies its writes. */
private const val MICROTASK = "null"

/** Ends a timed operation once a task ran, after every chain of microtasks: a few tenths of a millisecond more than [MICROTASK] at most. */
private const val TASK = "new Promise(done => { const channel = new MessageChannel(); channel.port1.onmessage = done; channel.port2.postMessage(null) })"

/**
 * Times the table operations of js-framework-benchmark and the reactivity graphs of Svelte on `benchmarks/table`, and writes the medians to
 * `build/lithe/benchmarks.md`. It only runs with `LITHE_BENCH` set. `LITHE_BENCH_DIST` points to another build of the same page, like a Svelte one,
 * which is measured instead, with the graphs if its page has the `#graph` field. `LITHE_BENCH_THROTTLE` slows the CPU down that many times.
 * `LITHE_BENCH_SETTLE=task` ends each operation after a task instead of the microtasks it queued, for a page that applies its writes later in a
 * chain of them, like Compose, whose frame clock the page ticks in a microtask.
 */
class BenchmarkTest {
	private val other = System.getenv("LITHE_BENCH_DIST")?.let { Path.of(it) }
	private val throttle = System.getenv("LITHE_BENCH_THROTTLE")?.toDouble() ?: 1.0
	private val profiled = System.getenv("LITHE_BENCH_PROFILE")
	private val settle = if (System.getenv("LITHE_BENCH_SETTLE") == "task") TASK else MICROTASK

	/**
	 * The functions where [profiled] spends its time over 40 runs: loading the page for `hydration`, or an operation, whose setup counts unless it is
	 * [STEADY]. Minified names only mean something on a build that isn't minified.
	 */
	private fun profile(url: String, profiled: String) = open(url) {
		val operation = if (profiled == "hydration") null else OPERATIONS.single { it.name == profiled }
		val steady = operation != null && operation.name in STEADY
		if (steady) eval("(async () => { ${operation.setup}; await $settle })()")
		send("Profiler.enable")
		send("Profiler.setSamplingInterval", buildJsonObject { put("interval", 50) })
		send("Profiler.start")
		if (operation == null) repeat(40) { navigate(url) }
		else {
			val setup = if (steady) "" else "${operation.setup}; await $settle;"
			eval("(async () => { for (let run = 0; run < 40; run++) { $setup ${operation.action}; await $settle } })()")
		}
		val nodes = send("Profiler.stop").getValue("profile").jsonObject.getValue("nodes") as JsonArray
		val hits = HashMap<String, Int>()
		for (node in nodes.map { it.jsonObject }) {
			val frame = node.getValue("callFrame").jsonObject
			val name = "${frame.getValue("functionName").jsonPrimitive.content}:${frame.getValue("lineNumber").jsonPrimitive.content}"
			hits.merge(name, node.getValue("hitCount").jsonPrimitive.int, Int::plus)
		}
		val total = hits.values.sum()
		hits.entries.sortedByDescending { it.value }.take(40).joinToString("\n") { (name, count) -> "${format(count * 100.0 / total)}% $name" }
	}

	@Test
	fun measure() {
		assumeTrue(System.getenv("LITHE_BENCH") != null, "Set LITHE_BENCH to run the benchmarks")
		assumeTrue(Chrome.executable != null, "No Chrome found, set CHROME to its path")
		val site = if (other == null) Site.of("benchmarks/table") else Site(other, 0)
		quiet.write {
			site.serve(client = ::marked) { url ->
				val report = StringBuilder("CPU throttling ${throttle}x, $WARMUP warm-up runs, times in ms.\n\n")
				if (profiled != null) return@serve println(profile(url, profiled))
				val (js, gzip) = site.sizes("app.mjs")
				report.append("`app.mjs`: $js bytes, $gzip gzip.\n\n")
				hydration(url, report)
				table(url, report)
				if (open(url) { string("String(!!document.querySelector('#graph'))") } == "true") graphs(url, report)
				val file = project.resolve("build/lithe/benchmarks.md")
				file.parent.createDirectories()
				file.writeText(report.toString())
				println(report)
			}
		}
	}

	private fun <T> open(url: String, setup: Page.() -> Unit = {}, block: Page.() -> T) = Chrome.shared.page().use { page ->
		page.answerSeconds = ANSWER_SECONDS
		page.beforeEveryLoad("window.__errors = []; addEventListener('error', event => __errors.push(event.message))")
		page.setup()
		page.navigate(url)
		page.send("Emulation.setCPUThrottlingRate", buildJsonObject { put("rate", throttle) })
		val result = page.block()
		assertEquals(emptyList(), (page.eval("__errors") as JsonArray).map { it.jsonPrimitive.content })
		result
	}

	/**
	 * The client marks its own start, and its end once the page applied its writes ([settle]), with the rows it has then, like `load.ts` of the harness.
	 * Timing from the end of parsing to `DOMContentLoaded` would also count the wait for the module to download and compile, about 40 ms of the 50 on a
	 * GitHub runner.
	 */
	private fun marked(client: String) =
		"performance.mark('start');$client\n;Promise.resolve($settle).then(() => performance.mark('end', { detail: document.querySelectorAll('#rows tr').length }));"

	/** The time the client runs, which hydrates the 1,000 rows of the page, see [marked]. */
	private fun hydration(url: String, report: StringBuilder) = open(url) {
		val times = List(WARMUP + 2 * SAMPLES) {
			navigate(url)
			val run = eval("(() => { const [start] = performance.getEntriesByName('start'); const [end] = performance.getEntriesByName('end'); return { time: end.startTime - start.startTime, rows: end.detail } })()").jsonObject
			assertEquals(1000, run.getValue("rows").jsonPrimitive.int, "rows hydrated when the client ended")
			run.getValue("time").jsonPrimitive.double
		}.drop(WARMUP)
		report.append("Hydration of 1k rows: ${median(times)} ms (± ${deviation(times)}, ${times.size} loads).\n\n")
	}

	/** `script` is the handler and the DOM writes, `total` adds the style and layout they cause. */
	private fun table(url: String, report: StringBuilder) {
		report.append("| Operation | script | ± | total | ± | DOM writes |\n|---|---:|---:|---:|---:|---|\n")
		for (operation in OPERATIONS) {
			val steady = operation.name in STEADY
			val (script, total) = open(url) {
				/** Runs samples until the last one ends, or until another would not fit in [CHUNK_MILLIS], when it gives `null` and is asked again. */
				val chunk = """
					(async () => {
						const state = window.__samples ??= { script: [], total: [], next: 0, started: false };
						const run = async action => { action(); await $settle };
						const begin = performance.now();
						let longest = 0;
						if ($steady && !state.started) { state.started = true; await run(() => { ${operation.setup} }); document.body.offsetHeight }
						while (state.next < ${WARMUP + operation.samples}) {
							if (performance.now() - begin + longest > $CHUNK_MILLIS) return null;
							const sampleStart = performance.now();
							const sample = state.next++;
							if (!$steady) await run(() => { ${operation.setup} });
							await new Promise(done => requestAnimationFrame(() => setTimeout(done)));
							const start = performance.now();
							await run(() => { ${operation.action} });
							const written = performance.now();
							document.body.offsetHeight;
							const painted = performance.now();
							if (sample >= $WARMUP) { state.script.push(written - start); state.total.push(painted - start) }
							longest = Math.max(longest, performance.now() - sampleStart);
						}
						return [state.script, state.total];
					})()
					"""
				val runs = generateSequence { eval(chunk) }.first { it is JsonArray } as JsonArray
				runs.map { samples -> (samples as JsonArray).map { it.jsonPrimitive.double } }
			}
			val writes = open(url, { beforeEveryLoad(COUNTERS) }) {
				string(
					"""
					(async () => {
						${operation.setup}; await $settle;
						window.__counts = {};
						${operation.action}; await $settle;
						return Object.entries(window.__counts).map(([name, count]) => name + ' ' + count).join(', ');
					})()
					""",
				)
			}
			report.append("| ${operation.name} | ${median(script)} | ${deviation(script)} | ${median(total)} | ${deviation(total)} | $writes |\n")
		}
		val memory = open(url) {
			fun heap(): Double {
				send("HeapProfiler.collectGarbage")
				return send("Runtime.getHeapUsage").getValue("usedSize").jsonPrimitive.double / 1_048_576
			}
			click("#clear")
			val empty = heap()
			click("#create10k")
			val full = heap()
			val nodes = string("String(document.querySelector('#rows').childNodes.length)")
			click("#clear")
			"\nHeap: ${format(empty)} MB empty, ${format(full)} MB with 10k rows, ${format(heap())} MB cleared. `<tbody>` holds $nodes nodes for 10k rows.\n"
		}
		report.append(memory)
	}

	/**
	 * Each step waits for what `step` returns: nothing on the pages that apply their writes in a microtask, which one `await` lets run, and on Compose the
	 * promise of the recomposer once idle.
	 */
	private fun graphs(url: String, report: StringBuilder) {
		report.append("\n| Graph | median | ± |\n|---|---:|---:|\n")
		for (name in GRAPHS) {
			val times = open(url) {
				type("#graph", name)
				val samples = eval(
					"""
					(async () => {
						const graph = window.graph, samples = [];
						for (let sample = 0; sample < ${WARMUP + SAMPLES}; sample++) {
							const start = performance.now();
							for (let step = 0; step < graph.iterations; step++) await graph.step(step);
							if (sample >= $WARMUP) samples.push(performance.now() - start);
							if (!graph.check()) return 'wrong value';
						}
						return samples;
					})()
					""",
				)
				(samples as JsonArray).map { it.jsonPrimitive.double }
			}
			report.append("| $name | ${median(times)} | ${deviation(times)} |\n")
		}
	}

	private fun format(value: Double) = "%.2f".format(Locale.ROOT, value)

	private fun median(values: List<Double>) = values.sorted().let { format((it[(it.size - 1) / 2] + it[it.size / 2]) / 2) }

	private fun deviation(values: List<Double>): String {
		val mean = values.average()
		return format(sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size))
	}
}
