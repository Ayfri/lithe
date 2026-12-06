/**
 * Writes the measured sections of the performance page of the website from `results/`: `bun page.ts`, after `sizes.ts`, both `load.ts` runs and `table.ts`.
 * It rewrites the start of the first paragraph (where and with what these sections were measured), the first table of the client size, page load, table
 * operations and reactivity sections, and the paragraphs that compare their numbers, so a run on another machine can't leave a claim the tables contradict.
 * The website reads the page at build time, so the `Website` workflow runs the benchmarks and this before each deployment.
 */
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { REPOSITORY } from "./repository.ts";
import type { Summary } from "./stats.ts";

/** `commit` is missing from the results measured before it was recorded. */
type Machine = { cpu: string; threads: number; memory: string; date: string; commit?: string };
type Size = { raw: number; gzip: number; brotli: number };
type Sizes = { todo: { build: string; js: Size; html: Size }[] };
type Load = Machine & { browser: string; rows: { build: string; throttle: number; script: Summary; ready: Summary; click: Summary }[] };
type Pages = "lithe" | "svelte" | "solid" | "compose";
type Table = Machine & { operations: ({ name: string } & Record<Pages, number[]>)[]; graphs: ({ name: string } & Record<Pages, number[]>)[]; heap: Record<Pages, number> };

const PAGE = join(REPOSITORY, "examples", "website", "site", "src", "jsMain", "resources", "markdown", "docs", "reference", "performance.md");
const result = <T>(name: string) => JSON.parse(readFileSync(join(import.meta.dirname, "results", `${name}.json`), "utf8")) as T;
const [sizes, localhost, slow, table] = [result<Sizes>("sizes"), result<Load>("load-localhost"), result<Load>("load-slow4g"), result<Table>("table")];

const BUILDS: Record<string, string> = { lithe: "Lithe", svelte: "Svelte", solid: "Solid", compose: "Compose HTML", "compose-runtime": "Compose runtime, a reference" };
const OPERATIONS: Record<string, string> = {
	"hydrate 1k": "Hydrate 1k rows (40 loads)",
	"create 1k": "Create 1k rows",
	"replace 1k": "Replace 1k rows",
	"update every 10th of 1k": "Update every 10th row",
	"select a row of 1k": "Select a row",
	"swap 2 rows of 1k": "Swap two rows",
	"last row first, 1k": "Move the last row first",
	"reverse 1k": "Reverse 1k rows",
	"remove a row of 1k": "Remove a row",
	"append 1k to 1k": "Append 1k rows",
	"clear 1k": "Clear 1k rows",
	"create 10k": "Create 10k rows",
	"select a row of 10k": "Select a row of 10k",
	"clear 10k": "Clear 10k rows",
};
const PAGES = ["lithe", "svelte", "solid", "compose"] as const;

const decimals = (value: number, digits: number) => value.toLocaleString("en-US", { minimumFractionDigits: digits, maximumFractionDigits: digits });
const ms = (value: number, digits = 1) => `${decimals(value, digits)} ms`;
const mean = (values: number[]) => values.reduce((sum, value) => sum + value, 0) / values.length;
/** `1.94` is `1.9`, `57.3` is `57`, `2228` is `2,200`: two significant digits are as many as times of different runs support. */
const times = (ratio: number) => (ratio < 10 ? decimals(ratio, 1) : Number(ratio.toPrecision(2)).toLocaleString("en-US"));

/** A Markdown table padded like the hand-written ones, its first column left-aligned and the numbers right-aligned. */
function markdownTable(header: string[], rows: string[][]): string[] {
	const widths = header.map((title, column) => Math.max(title.length, ...rows.map((row) => row[column]!.length)));
	const line = (cells: string[], numbers: boolean) =>
		`| ${cells.map((cell, column) => (numbers && column > 0 ? cell.padStart(widths[column]!) : cell.padEnd(widths[column]!))).join(" | ")} |`;
	const rule = `|${widths.map((width, column) => (column === 0 ? "-".repeat(width + 2) : `${"-".repeat(width + 1)}:`)).join("|")}|`;
	return [line(header, false), rule, ...rows.map((row) => line(row, true))];
}

/** Wraps [text] at the width of the page's own paragraphs. */
function wrap(text: string, width = 155): string[] {
	const lines: string[] = [];
	let current = "";
	for (const word of text.split(" ")) {
		if (current && current.length + 1 + word.length > width) {
			lines.push(current);
			current = word;
		} else current = current ? `${current} ${word}` : word;
	}
	return [...lines, current];
}

const lines = readFileSync(PAGE, "utf8").split("\n");

/** The line range of the first table under the heading [section], and of the paragraph that follows it. */
function locate(section: string) {
	const heading = lines.indexOf(`## ${section}`);
	if (heading < 0) throw new Error(`no section ${section} in ${PAGE}`);
	const start = lines.findIndex((line, index) => index > heading && line.startsWith("|"));
	let end = start;
	while (lines[end + 1]?.startsWith("|")) end++;
	const paragraph = end + 2;
	let paragraphEnd = paragraph;
	while (lines[paragraphEnd + 1]?.trim()) paragraphEnd++;
	return { start, end, paragraph, paragraphEnd };
}

/** Replaces the table of [section], and the paragraph after it when [paragraph] is given, from the end of the page up so the earlier ranges hold. */
const edits: { section: string; rows: string[]; paragraph?: string }[] = [];

edits.push({
	section: "Client size",
	rows: markdownTable(
		["`app.mjs` of `todo`", "Raw", "gzip", "Brotli"],
		sizes.todo.map(({ build, js }) => [BUILDS[build]!, js.raw.toLocaleString("en-US"), js.gzip.toLocaleString("en-US"), js.brotli.toLocaleString("en-US")]),
	),
});

const loadRow = (load: Load, build: string, throttle: number) => load.rows.find((row) => row.build === build && row.throttle === throttle)!;
const loadBuilds = [...new Set(localhost.rows.map((row) => row.build))];
const hydration = (build: string) => {
	const { min, max } = loadRow(localhost, build, 1).script;
	return `${decimals(min, 1)} to ${decimals(max, 1)} ms`;
};
const ratio = (load: Load, measure: "script" | "ready" | "click", throttle: number) =>
	times(loadRow(load, "compose", throttle)[measure].median / loadRow(load, "lithe", throttle)[measure].median);
edits.push({
	section: "Page load",
	rows: markdownTable(
		["Build", "CPU", "Hydrate", "Ready", "Click", "Ready on slow 4G"],
		[1, 4].flatMap((throttle) =>
			loadBuilds.map((build) => {
				const row = loadRow(localhost, build, throttle);
				return [BUILDS[build]!, `${throttle}x`, ms(row.script.median), ms(row.ready.median), ms(row.click.median), ms(loadRow(slow, build, throttle).ready.median)];
			}),
		),
	),
	paragraph: `${loadRow(localhost, "lithe", 1).script.samples} loads on localhost, ${loadRow(slow, "lithe", 1).script.samples} on Chrome's slow 4G preset (150 ms round trip, 1.6 Mbit/s). At 1x, hydrating takes ${hydration("lithe")} on Lithe, ${hydration("svelte")} on Svelte and ${hydration("solid")} on Solid. Compose HTML composes the page in the browser where the others hydrate it, which takes ${ratio(localhost, "script", 4)} times the script time of Lithe at 4x, and a click takes ${ratio(localhost, "click", 4)} times as long. On slow 4G its page is ready after ${ratio(slow, "ready", 1)} times as long, most of it the download of its client.`,
});

edits.push({
	section: "Table operations",
	rows: markdownTable(
		["Operation", ...PAGES.map((page) => BUILDS[page]!)],
		[
			...table.operations.map((operation) => {
				const name = OPERATIONS[operation.name];
				if (!name) throw new Error(`no name for the operation ${operation.name}`);
				return [name, ...PAGES.map((page) => ms(mean(operation[page])))];
			}),
			["Heap with 10k rows", ...PAGES.map((page) => `${decimals(table.heap[page], 1)} MB`)],
		],
	),
});

const graphs = table.graphs.map((graph) => ({ name: graph.name, ...Object.fromEntries(PAGES.map((page) => [page, mean(graph[page])])) }) as { name: string } & Record<Pages, number>);
/** Within 5% of the faster of Svelte and Solid, a graph is a tie: two runs move by more than that. */
const versus = graphs.map((graph) => ({ name: `\`${graph.name}\``, ratio: Math.min(graph.svelte, graph.solid) / graph.lithe }));
const ahead = versus.filter((graph) => graph.ratio >= 1.05);
const level = versus.filter((graph) => graph.ratio < 1.05 && graph.ratio > 1 / 1.05).map((graph) => graph.name);
const behind = versus.filter((graph) => graph.ratio <= 1 / 1.05).map((graph) => graph.name);
const span = ahead.length > 0 ? `, ${times(Math.min(...ahead.map((graph) => graph.ratio)))} to ${times(Math.max(...ahead.map((graph) => graph.ratio)))} times as fast` : "";
const list = (names: string[]) => (names.length > 1 ? `${names.slice(0, -1).join(", ")} and ${names.at(-1)}` : names[0]!);
const compose = graphs.map((graph) => graph.compose / graph.lithe);
const lead =
	ahead.length === graphs.length
		? `Lithe is ahead on every graph${span} as the faster of Svelte and Solid.`
		: `Lithe is ahead of the faster of Svelte and Solid on ${ahead.length} of the ${graphs.length} graphs${span}${level.length > 0 ? `, level on ${list(level)}` : ""}${behind.length > 0 ? `, and behind on ${list(behind)}` : ""}.`;
edits.push({
	section: "Reactivity",
	rows: markdownTable(
		["Graph", ...PAGES.map((page) => BUILDS[page]!)],
		graphs.map((graph) => [graph.name, ...PAGES.map((page) => ms(graph[page], graph[page] < 10 ? 2 : 1))]),
	),
	paragraph: `${lead} Compose has no effect outside a composition: only a composable follows what it reads. The table page of Compose HTML runs the same graphs with \`mutableIntStateOf\` and \`derivedStateOf\`, and a composable that reads the value where the others have an effect, which composes again when it changes, each step waiting for the recomposer to be idle. That takes ${times(Math.min(...compose))} to ${times(Math.max(...compose))} times as long as Lithe, and the chart leaves it out like the table operations.`,
});

for (const { section, rows, paragraph } of edits.reverse()) {
	const at = locate(section);
	if (paragraph) lines.splice(at.paragraph, at.paragraphEnd - at.paragraph + 1, ...wrap(paragraph));
	lines.splice(at.start, at.end - at.start + 1, ...rows);
}

/** The setup paragraph, which the website shows above its charts: its first part is written here, the rest from "The other figures" is the page's own. */
const version = (name: string) => (JSON.parse(readFileSync(join(import.meta.dirname, "node_modules", name, "package.json"), "utf8")) as { version: string }).version;
const kotlin = /kotlin:\s*\n\s*version: (\S+)/.exec(readFileSync(join(REPOSITORY, "kotlin.module-template.yaml"), "utf8"))![1];
const composeHtml = /html-core:([\d.]+)/.exec(readFileSync(join(REPOSITORY, "benchmarks", "todo-compose-html", "build.gradle.kts"), "utf8"))![1];
const commit = localhost.commit ?? execFileSync("git", ["rev-parse", "--short", "HEAD"], { cwd: REPOSITORY, encoding: "utf8" }).trim();
const where = process.env.GITHUB_ACTIONS ? "are measured again before a deployment of this site when the code they measure changed, on a GitHub Actions runner" : "come from one machine";
const system = process.platform === "win32" ? "Windows" : process.platform === "darwin" ? "macOS" : "Linux";
const setup = `The [client sizes](#client-size), the [page load](#page-load), the [table operations](#table-operations) and the [reactivity](#reactivity) ${where}: an ${localhost.cpu} (${localhost.threads} threads, ${localhost.memory} RAM) on ${system}, with **Kotlin ${kotlin} and Svelte ${version("svelte")}**, Solid ${version("solid-js")}, Compose HTML ${composeHtml}, esbuild ${version("esbuild")}, Bun ${Bun.version} and headless Chrome ${localhost.browser.split("/")[1]!.split(".")[0]}, at commit \`${commit}\` on ${localhost.date}.`;
const first = lines.findIndex((line, index) => index > 0 && line.trim() !== "");
let last = first;
while (lines[last + 1]?.trim()) last++;
const paragraph = lines.slice(first, last + 1).join(" ");
const own = paragraph.indexOf("The other figures");
if (own < 0) throw new Error(`the first paragraph of ${PAGE} has no "The other figures"`);
lines.splice(first, last - first + 1, ...wrap(`${setup} ${paragraph.slice(own)}`));

await Bun.write(PAGE, lines.join("\n"));
console.log(`${PAGE} written from the results of ${localhost.date}`);
