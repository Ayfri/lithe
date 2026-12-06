/**
 * Times the table operations and the reactivity graphs on `benchmarks/table` and on its versions with Svelte, Solid and Compose, taking turns, and
 * writes `results/table.json`: `bun table.ts <rounds>`. `bun run svelte` and `bun run solid` build their pages first, and this builds the Compose one.
 * The times come from the end to end test `BenchmarkTest`, whose report this reads.
 */
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { machine } from "./chrome.ts";
import { kotlin, REPOSITORY } from "./repository.ts";
import { save } from "./stats.ts";

const rounds = Number(process.argv[2] ?? 2);
const PAGES = ["lithe", "svelte", "solid", "compose"] as const;
type Page = (typeof PAGES)[number];

/** Without a folder, the test builds `benchmarks/table` itself, and an empty `LITHE_BENCH_DIST` would name the current one. */
const folders: Record<Page, string | undefined> = {
	lithe: undefined,
	svelte: join(import.meta.dirname, "out", "svelte", "table", "site"),
	solid: join(import.meta.dirname, "out", "solid", "table", "site"),
	compose: join(REPOSITORY, "build", "lithe", "table-compose", "dist"),
};

type Run = { operations: Map<string, number>; graphs: Map<string, number>; heap: number; gzip: number };

async function measure(page: Page): Promise<Run> {
	const dist = folders[page];
	/**
	 * Compose applies a write in a chain of microtasks, which the end of one operation waits for. One operation takes it up to 22 s, so it has 5 samples
	 * after 2 warm-up runs instead of 20 after 5. See `BenchmarkTest`.
	 */
	const compose: Record<string, string> = page === "compose" ? { LITHE_BENCH_SETTLE: "task", LITHE_BENCH_WARMUP: "2", LITHE_BENCH_SAMPLES: "5" } : {};
	await kotlin(["test", "-m", "e2e", "--include-classes=*BenchmarkTest"], { env: { LITHE_BENCH: "1", ...compose, ...(dist && { LITHE_BENCH_DIST: dist }) } });
	const report = readFileSync(join(REPOSITORY, "build", "lithe", "benchmarks.md"), "utf8");
	const find = (pattern: RegExp) => {
		const match = pattern.exec(report);
		if (!match) throw new Error(`the report has no ${pattern}:\n${report}`);
		return Number(match[1]);
	};
	const operations = new Map([["hydrate 1k", find(/Hydration of 1k rows: ([\d.]+) ms/)]]);
	/** `| name | script | ± | total | ± | writes |`, the graphs have fewer columns. */
	for (const [, name, script] of report.matchAll(/^\| ([^|]+?) \| ([\d.]+) \| [\d.]+ \| [\d.]+ \| [\d.]+ \|/gm)) operations.set(name!, Number(script));
	/** `| name | median | ± |`. */
	const graphs = new Map<string, number>();
	for (const [, name, median] of report.matchAll(/^\| (\w+) \| ([\d.]+) \| [\d.]+ \|$/gm)) graphs.set(name!, Number(median));
	if (graphs.size !== 10) throw new Error(`${page} has ${graphs.size} graphs:\n${report}`);
	return { operations, graphs, heap: find(/([\d.]+) MB with 10k rows/), gzip: find(/(\d+) gzip/) };
}

await kotlin(["run", "-m", "cli", "--", "benchmarks/table-compose"]);
const runs: Record<Page, Run[]> = { lithe: [], svelte: [], solid: [], compose: [] };
for (let round = 0; round < rounds; round++) {
	/** Each round starts with another page, so a drift of the machine hits them alike. */
	for (let turn = 0; turn < PAGES.length; turn++) {
		const page = PAGES[(round + turn) % PAGES.length]!;
		/** Compose runs one round: it takes most of the time of a round, and its times are 10 to 1,000 times the others', which a second round can't change. */
		if (page === "compose" && round > 0) continue;
		runs[page].push(await measure(page));
		console.log(`round ${round + 1}: ${page} measured`);
	}
}

const mean = (values: number[]) => Math.round((values.reduce((sum, value) => sum + value, 0) / values.length) * 100) / 100;
const series = (read: (run: Run) => number) => Object.fromEntries(PAGES.map((page) => [page, runs[page].map(read)]));
await save("table", {
	...machine(),
	rounds,
	operations: [...runs.lithe[0]!.operations.keys()].map((name) => ({ name, ...series((run) => run.operations.get(name)!) })),
	graphs: [...runs.lithe[0]!.graphs.keys()].map((name) => ({ name, ...series((run) => run.graphs.get(name)!) })),
	heap: Object.fromEntries(PAGES.map((page) => [page, mean(runs[page].map((run) => run.heap))])),
	gzip: Object.fromEntries(PAGES.map((page) => [page, runs[page][0]!.gzip])),
});
