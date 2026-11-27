/**
 * Times the table operations on `benchmarks/table` and on its Svelte version, taking turns, and writes `results/table.json`: `bun table.ts <rounds>`.
 * `bun run svelte` builds the Svelte page first. The times come from the end to end test `BenchmarkTest`, whose report this reads.
 */
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { machine } from "./chrome.ts";
import { kotlin, REPOSITORY } from "./repository.ts";
import { save } from "./stats.ts";

const rounds = Number(process.argv[2] ?? 2);
/** Without a folder, the test builds `benchmarks/table` itself, and an empty `LITHE_BENCH_DIST` would name the current one. */
const pages: { lithe?: string; svelte: string } = { svelte: join(import.meta.dirname, "out", "table", "site") };

type Run = { operations: Map<string, number>; heap: number; gzip: number };

async function measure(dist?: string): Promise<Run> {
	await kotlin(["test", "-m", "e2e", "--include-classes=*BenchmarkTest"], { env: { LITHE_BENCH: "1", ...(dist && { LITHE_BENCH_DIST: dist }) } });
	const report = readFileSync(join(REPOSITORY, "build", "lithe", "benchmarks.md"), "utf8");
	const find = (pattern: RegExp) => {
		const match = pattern.exec(report);
		if (!match) throw new Error(`the report has no ${pattern}:\n${report}`);
		return Number(match[1]);
	};
	const operations = new Map([["hydrate 1k", find(/Hydration of 1k rows: ([\d.]+) ms/)]]);
	/** `| name | script | ± | total | ± | writes |`, the graphs have fewer columns. */
	for (const [, name, script] of report.matchAll(/^\| ([^|]+?) \| ([\d.]+) \| [\d.]+ \| [\d.]+ \| [\d.]+ \|/gm)) operations.set(name!, Number(script));
	return { operations, heap: find(/([\d.]+) MB with 10k rows/), gzip: find(/(\d+) gzip/) };
}

const runs: Record<"lithe" | "svelte", Run[]> = { lithe: [], svelte: [] };
for (let round = 0; round < rounds; round++) {
	for (const page of round % 2 === 0 ? (["lithe", "svelte"] as const) : (["svelte", "lithe"] as const)) {
		runs[page].push(await measure(pages[page]));
		console.log(`round ${round + 1}: ${page} measured`);
	}
}

const mean = (values: number[]) => Math.round((values.reduce((sum, value) => sum + value, 0) / values.length) * 100) / 100;
await save("table", {
	...machine(),
	rounds,
	operations: [...runs.lithe[0]!.operations.keys()].map((name) => ({
		name,
		lithe: runs.lithe.map((run) => run.operations.get(name)!),
		svelte: runs.svelte.map((run) => run.operations.get(name)!),
	})),
	heap: { lithe: mean(runs.lithe.map((run) => run.heap)), svelte: mean(runs.svelte.map((run) => run.heap)) },
	gzip: { lithe: runs.lithe[0]!.gzip, svelte: runs.svelte[0]!.gzip },
});
