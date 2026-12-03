/**
 * Draws the charts of the performance and optimizations pages of the website from `results/`: `bun charts.ts`. They are static SVG files, so every bar carries its
 * value, and they follow the color scheme of the system.
 */
import { join } from "node:path";
import type { Summary } from "./stats.ts";

/**
 * A build keeps its color in every chart. The four pass the color blindness checks in this order, in light and dark. The reference build of `todo` on
 * a runtime made with Compose (`compose-runtime` in `results/`) stays in the tables of the performance page only.
 */
const SERIES = { lithe: "Lithe", svelte: "Svelte", solid: "Solid", compose: "Compose HTML" } as const;
type Series = keyof typeof SERIES;
const charted = (build: string): build is Series => build in SERIES;

/**
 * The mark of each build, drawn next to its name: the logo of Lithe in its own colors, and the other marks in the color of the bars of their build. They are
 * read from the components of the website, `Logo.lithe` and `Brands.kt`, so the charts draw the marks the site shows.
 */
const components = join(import.meta.dirname, "..", "..", "examples", "website", "site", "src", "jsMain", "kotlin", "website", "components");
const [logo, brands] = await Promise.all([Bun.file(join(components, "Logo.lithe")).text(), Bun.file(join(components, "Brands.kt")).text()]);
/** Compose's mark comes from `composeMark()` of `Brands.kt`, a function of an optional `fill`: its template is read without that part, so the bars give the color. */
const markOf = (series: Series) =>
	series === "compose"
		? brands.match(/fun composeMark\(.*?\n\t"""(.*?)"""/s)![1]!.replace(/\$\{fill.*?orEmpty\(\)\}/, "")
		: brands.match(new RegExp(`"${series}" to """(.*?)"""`))![1];
const brand = (series: Series) => `<svg viewBox="0 0 24 24" fill="var(--${series})">${markOf(series)}</svg>`;
const MARKS: Record<Series, string> = {
	lithe: `<svg viewBox="0 0 64 64">${logo.match(/<svg[^>]*>([\s\S]*?)<\/svg>/)![1]!.replace(/<\/?g[^>]*>/g, "").replace(/\s*\n\s*/g, "")}</svg>`,
	svelte: brand("svelte"),
	solid: brand("solid"),
	compose: brand("compose"),
};
const MARK = 14;
const mark = (series: Series, x: number, y: number) => MARKS[series].replace("<svg ", `<svg x="${x}" y="${y}" width="${MARK}" height="${MARK}" `);

type Bar = { series: Series; value: number; text: string };
type Row = { label: string; bars: Bar[] };
type Panel = { title: string; rows: Row[] };

const WIDTH = 720;
const LABELS = 210;
const VALUES = 90;
const BAR = 14;
const GAP = 2;
const escape = (text: string) => text.replaceAll("&", "&amp;").replaceAll("<", "&lt;").replaceAll(">", "&gt;");

const STYLE = `
	svg { --surface: #ffffff; --text: #191919; --muted: #666666; --axis: #c2c2c2; --lithe: #257de0; --svelte: #f47230; --solid: #a855d6; --compose: #00b894; }
	.top { fill: #8a9094; } .front { fill: #3a3f42; } .side { fill: #16191b; }
	.island-top { fill: #8ff3e0; } .island-front { fill: #2ee6c5; } .island-side { fill: #2b98c9; }
	@media (prefers-color-scheme: dark) {
		svg { --surface: #191919; --text: #efefef; --muted: #9c9c9c; --axis: #474747; --lithe: #338ced; --svelte: #e76624; --solid: #b36be0; --compose: #00a888; }
		.top { fill: #ececea; } .front { fill: #b4b8ba; } .side { fill: #5d6164; }
	}
	text { font: 13px system-ui, -apple-system, "Segoe UI", sans-serif; fill: var(--text); }
	.title { font-weight: 600; font-size: 14px; }
	.muted { fill: var(--muted); }
	.value { font-variant-numeric: tabular-nums; }`;

/** A bar with a square foot on the axis and a rounded end. */
function bar(x: number, y: number, width: number, series: Series) {
	const radius = Math.min(4, width);
	const path = `M${x} ${y}h${width - radius}q${radius} 0 ${radius} ${radius}v${BAR - 2 * radius}q0 ${radius} -${radius} ${radius}h-${width - radius}z`;
	return `<path d="${path}" fill="var(--${series})"/>`;
}

/** Each panel has a scale of its own, from zero to its largest value. */
function chart(label: string, panels: Panel[]): string {
	const series = [...new Set(panels.flatMap((panel) => panel.rows.flatMap((row) => row.bars.map((value) => value.series))))];
	const parts: string[] = [];
	let y = 16;
	/** Rows name their build already when each holds one bar. */
	if (panels.some((panel) => panel.rows.some((row) => row.bars.length > 1))) {
		let x = 16;
		for (const name of series) {
			parts.push(`<rect x="${x}" y="${y - 9}" width="10" height="10" rx="2" fill="var(--${name})"/>${mark(name, x + 16, y - 11)}<text x="${x + 36}" y="${y}">${SERIES[name]}</text>`);
			x += 110;
		}
		y += 26;
	}
	for (const panel of panels) {
		parts.push(`<text class="title" x="16" y="${y}">${escape(panel.title)}</text>`);
		y += 14;
		const largest = Math.max(...panel.rows.flatMap((row) => row.bars.map((value) => value.value)));
		const top = y;
		for (const row of panel.rows) {
			const height = row.bars.length * BAR + (row.bars.length - 1) * GAP;
			/** A row that is a build gets its mark, in a column of its own so the marks line up, with the name after it. */
			const build = row.bars.length === 1 && SERIES[row.bars[0]!.series] === row.label ? row.bars[0]!.series : null;
			if (build) parts.push(`${mark(build, LABELS - 96, y + height / 2 - MARK / 2)}<text x="${LABELS - 76}" y="${y + height / 2 + 4.5}">${row.label}</text>`);
			else parts.push(`<text class="muted" x="${LABELS - 8}" y="${y + height / 2 + 4.5}" text-anchor="end">${escape(row.label)}</text>`);
			for (const [index, value] of row.bars.entries()) {
				const width = Math.max(1, (value.value / largest) * (WIDTH - LABELS - VALUES));
				const top = y + index * (BAR + GAP);
				parts.push(bar(LABELS, top, width, value.series));
				parts.push(`<text class="value" x="${LABELS + width + 8}" y="${top + BAR - 2.5}">${escape(value.text)}</text>`);
			}
			y += height + 10;
		}
		parts.push(`<line x1="${LABELS - 0.5}" y1="${top - 4}" x2="${LABELS - 0.5}" y2="${y - 6}" stroke="var(--axis)"/>`);
		y += 22;
	}
	const height = y - 12;
	return [
		`<svg xmlns="http://www.w3.org/2000/svg" width="${WIDTH}" height="${height}" viewBox="0 0 ${WIDTH} ${height}" role="img" aria-label="${escape(label)}">`,
		`<style>${STYLE}\n</style>`,
		`<rect width="${WIDTH}" height="${height}" rx="8" fill="var(--surface)"/>`,
		...parts,
		"</svg>",
		"",
	].join("\n");
}

type Load = { rows: { build: string; throttle: number; script: Summary; ready: Summary; click: Summary }[] };
type Table = { operations: ({ name: string } & Record<Series, number[]>)[] };
type Sizes = { examples: { example: string; js: { brotli: number } | null }[]; todo: { build: string; js: { brotli: number } }[] };

const result = <T>(name: string) => Bun.file(join(import.meta.dirname, "results", `${name}.json`)).json() as Promise<T>;
const write = (name: string, svg: string) => Bun.write(join(import.meta.dirname, "..", "..", "examples", "website", "site", "src", "jsMain", "resources", "public", "docs", "charts", `${name}.svg`), svg);
const kilobytes = (bytes: number) => `${(bytes / 1000).toFixed(1)} KB`;
const milliseconds = (value: number) => `${value < 10 ? value.toFixed(1) : Math.round(value)} ms`;

const [localhost, slow, table, sizes] = await Promise.all([
	result<Load>("load-localhost"),
	result<Load>("load-slow4g"),
	result<Table>("table"),
	result<Sizes>("sizes"),
]);

await write(
	"todo-size",
	chart("JavaScript of the todo page, Brotli", [{
		title: "JavaScript of the todo page, compressed with Brotli",
		rows: sizes.todo.flatMap(({ build, js }) =>
			charted(build) ? [{ label: SERIES[build], bars: [{ series: build, value: js.brotli, text: kilobytes(js.brotli) }] }] : [],
		),
	}]),
);

const loads = (title: string, load: Load, throttle: number, measure: "script" | "ready" | "click"): Panel => ({
	title,
	rows: load.rows.flatMap(({ build, throttle: rate, [measure]: { median } }) =>
		charted(build) && rate === throttle ? [{ label: SERIES[build], bars: [{ series: build, value: median, text: milliseconds(median) }] }] : [],
	),
});

await write(
	"todo-load",
	chart("Load and click times of the todo page on a CPU slowed 4 times", [
		loads("Running the script and hydrating, CPU slowed 4 times", localhost, 4, "script"),
		loads("Navigation to hydrated page, slow 4G, CPU slowed 4 times", slow, 4, "ready"),
		loads("Click to updated page, CPU slowed 4 times", localhost, 4, "click"),
	]),
);

const mean = (values: number[]) => values.reduce((sum, value) => sum + value, 0) / values.length;
/** Compose takes 10 to 1,000 times longer on most rows, which flattens the bars of the others: it stays in the tables. */
const operations = table.operations.map((operation) => ({
	label: operation.name,
	bars: (["lithe", "svelte", "solid"] as const).map((series) => {
		const value = mean(operation[series]);
		return { series, value, text: milliseconds(value) };
	}),
}));
/** The operations on a few rows take a few milliseconds at most, which the scale of the others would flatten. */
const few = new Set(["update every 10th of 1k", "select a row of 1k", "swap 2 rows of 1k", "last row first, 1k", "remove a row of 1k"]);

await write(
	"table-operations",
	chart("Table operations, Lithe, Svelte and Solid", [
		{ title: "Whole lists", rows: operations.filter((row) => !few.has(row.label)) },
		{ title: "A few rows of 1,000", rows: operations.filter((row) => few.has(row.label)) },
	]),
);

await write(
	"example-sizes",
	chart("JavaScript of each example, Brotli", [{
		title: "JavaScript of each example, compressed with Brotli",
		rows: sizes.examples.toSorted((a, b) => (a.js?.brotli ?? 0) - (b.js?.brotli ?? 0)).map(({ example, js }) => ({
			label: example,
			bars: [{ series: "lithe" as const, value: js?.brotli ?? 0, text: js ? kilobytes(js.brotli) : "none" }],
		})),
	}]),
);

/** The charts below are the ones of the optimizations page. */
const performance = await Bun.file(join(import.meta.dirname, "..", "..", "examples", "website", "site", "src", "jsMain", "resources", "markdown", "docs", "reference", "performance.md")).text();

/**
 * The rows of the `index`th table under `heading` of the performance page. The minification and the phases of a build have no file in `results/`, so their numbers
 * are read from the tables of that page, which holds them, rather than copied here.
 */
function tableOf(heading: string, index: number): string[][] {
	const lines = performance.split("\n");
	const tables: string[][][] = [];
	let inside = false;
	for (const line of lines.slice(lines.indexOf(heading) + 1)) {
		if (line.startsWith("#")) break;
		if (line.startsWith("|")) {
			const cells = line.split("|").slice(1, -1).map((cell) => cell.trim());
			if (inside) tables.at(-1)!.push(cells);
			else tables.push([cells]);
		}
		inside = line.startsWith("|");
	}
	return tables[index]!.slice(2);
}
const count = (cell: string | undefined) => Number.parseInt(cell!.replaceAll(",", ""));
const duration = (value: number) => (value < 1000 ? milliseconds(value) : `${(value / 1000).toFixed(2)} s`);

/** The row labels of the minification table are code spans that don't fit the column, so each step has a short name. */
const STEPS = ["As linked", "esbuild alone", "As the site build writes it"];
const minification = tableOf("### Minification", 0);
const steps = (title: string, column: number): Panel => ({
	title,
	rows: minification.map((row, step) => ({ label: STEPS[step]!, bars: [{ series: "lithe", value: count(row[column]), text: kilobytes(count(row[column])) }] })),
});

await write(
	"size-journey",
	chart("What the minification of a site build does to the todo client", [steps("JavaScript of the todo example, raw", 4), steps("JavaScript of the todo example, compressed with Brotli", 6)]),
);

const phases = tableOf("## Site builds", 1);
const phase = (title: string, column: number): Panel => ({
	title,
	rows: phases.map((row) => ({ label: row[0]!, bars: [{ series: "lithe", value: count(row[column]), text: `${count(row[column]).toLocaleString("en")} ms` }] })),
});

await write(
	"build-phases",
	chart("Phases of a site build in a warm JVM", [phase("The markup example, a small page", 1), phase("The todo example, a to-do list page", 2)]),
);

/** Compose takes 40 to 1,000 times longer on each graph, which flattens the bars of the others: it stays in the table, as for the operations. */
type Graphs = { graphs: ({ name: string } & Record<Series, number[]>)[] };
const graphs = ((await result<Graphs>("table")).graphs);
await write(
	"reactivity",
	chart("Reactivity graphs, Lithe, Svelte and Solid", [{
		title: "Time of a step of each graph",
		rows: graphs.map((graph) => ({
			label: graph.name,
			bars: (["lithe", "svelte", "solid"] as const).map((series) => ({ series, value: mean(graph[series]), text: `${mean(graph[series]).toFixed(2)} ms` })),
		})),
	}]),
);

/** The edit of a Kotlin file is measured on `hello`, a smaller app than `todo`, so it stays out of the chart. */
type Rebuild = { dev: Record<"text" | "expression" | "script" | "style" | "resource", { median: number }> };
const { dev } = await result<Rebuild>("rebuild");
const EDITS = {
	resource: "A stylesheet of resources/",
	text: "A text of the markup",
	style: "The style block of a component",
	script: "Code of a mount block",
	expression: "An expression of the markup",
} as const;

await write(
	"dev-server-edits",
	chart("Time from a save to the event the browser receives, by kind of edit", [{
		title: "From a save to the event of the dev server, on the todo example",
		rows: Object.entries(EDITS)
			.map(([edit, label]) => ({ label, value: dev[edit as keyof typeof EDITS].median }))
			.toSorted((a, b) => a.value - b.value)
			.map(({ label, value }) => ({ label, bars: [{ series: "lithe" as const, value, text: duration(value) }] })),
	}]),
);

/** A box of a diagram: `lithe` for what runs in the browser, `quiet` for what is built once, `absent` for what isn't shipped. */
type Kind = "lithe" | "quiet" | "absent";
const DIAGRAM_STYLE = `
	.box { fill: var(--surface); stroke: var(--axis); stroke-width: 1.5; }
	.lithe { fill: var(--lithe); fill-opacity: .16; stroke: var(--lithe); }
	.absent { stroke-dasharray: 5 4; }
	.arrow { fill: none; stroke: var(--muted); stroke-width: 1.5; }
	.head { fill: var(--muted); }
	.small { font-size: 12px; }
	.middle { text-anchor: middle; }`;

const box = (x: number, y: number, width: number, height: number, kind: Kind = "quiet") => `<rect class="box ${kind}" x="${x}" y="${y}" width="${width}" height="${height}" rx="6"/>`;
const words = (x: number, y: number, text: string, classes = "") => `<text class="${classes}" x="${x}" y="${y}">${escape(text)}</text>`;
/** A line with an arrow head at its end, given as the points it goes through. */
const arrow = (...points: [number, number][]) => {
	const [x, y] = points.at(-1)!;
	const [fromX, fromY] = points.at(-2)!;
	const angle = Math.atan2(y - fromY, x - fromX) * (180 / Math.PI);
	return `<path class="arrow" d="M${points.map(([px, py]) => `${px} ${py}`).join("L")}"/><path class="head" transform="translate(${x} ${y}) rotate(${angle})" d="M0 0L-8 -4V4z"/>`;
};

function diagram(label: string, width: number, height: number, parts: string[]): string {
	return [
		`<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}" viewBox="0 0 ${width} ${height}" role="img" aria-label="${escape(label)}">`,
		`<style>${STYLE}${DIAGRAM_STYLE}\n</style>`,
		`<rect width="${width}" height="${height}" rx="8" fill="var(--surface)"/>`,
		...parts,
		"</svg>",
		"",
	].join("\n");
}

/** A page drawn as a column of blocks, the `lithe` ones being what the browser runs. */
function page(x: number, y: number, width: number, blocks: { name: string; kind: Kind; height: number }[], frame: Kind = "quiet"): string[] {
	const parts = [box(x, y, width, blocks.reduce((total, block) => total + block.height + 8, 8), frame)];
	let top = y + 8;
	for (const block of blocks) {
		parts.push(box(x + 8, top, width - 16, block.height, block.kind));
		parts.push(words(x + width / 2, top + block.height / 2 + 4, block.name, "small middle"));
		top += block.height + 8;
	}
	return parts;
}

const todoScript = sizes.todo.find(({ build }) => build === "lithe")!.js.brotli;

const COLUMN = 216;
const STEP = COLUMN + 20;
const parts: string[] = [];
const columns = [
	{
		title: "A static page",
		note: "Nothing on it can change",
		blocks: [["Header", "quiet", 28], ["Article", "quiet", 52], ["Footer", "quiet", 28]],
		script: "none",
		size: "0 B of JavaScript, the static example",
	},
	{
		title: "A page with islands",
		note: "Only some components can change",
		blocks: [["Header", "quiet", 28], ["Counter", "lithe", 28], ["Article", "quiet", 28], ["Search", "lithe", 28]],
		script: "the islands only",
		size: "only the code of the islands",
	},
	{
		title: "A page that hydrates whole",
		note: "The root needs the browser",
		blocks: [["Header", "lithe", 28], ["Counter", "lithe", 28], ["Article", "lithe", 28], ["Search", "lithe", 28]],
		script: "the whole page",
		size: `${kilobytes(todoScript)} for todo, with Brotli`,
	},
] as const;
for (const [index, column] of columns.entries()) {
	const x = 16 + index * STEP;
	parts.push(words(x, 28, column.title, "title"), words(x, 46, column.note, "small muted"));
	parts.push(...page(x, 58, COLUMN, column.blocks.map(([name, kind, height]) => ({ name, kind, height })), index === 2 ? "lithe" : "quiet"));
	parts.push(box(x, 214, 60, 26), words(x + 30, 231, "HTML", "small middle"));
	parts.push(box(x + 68, 214, 60, 26), words(x + 98, 231, "CSS", "small middle"));
	const kind: Kind = column.script === "none" ? "absent" : "lithe";
	parts.push(box(x + 136, 214, 80, 26, kind), words(x + 176, 231, "app.mjs", "small middle"));
	parts.push(words(x, 262, `app.mjs: ${column.script}`, "small"), words(x, 280, column.size, "small muted"));
}
await write(
	"what-ships",
	diagram("What a page ships: a static page has no JavaScript, a page with islands has the code of its islands, a page that needs the browser at its root hydrates whole", 720, 300, parts),
);

/** A box with its name and a line under it, centered. */
const labeled = (x: number, y: number, name: string, note: string, kind: Kind = "quiet") => [
	box(x, y, 130, 64, kind),
	words(x + 65, y + 28, name, "title middle"),
	words(x + 65, y + 47, note, "small muted middle"),
];
await write(
	"two-outputs",
	diagram("One .lithe file becomes two outputs: an HTML writer that renders the page on the JVM, and DOM code that hydrates it in the browser", 720, 232, [
		...labeled(16, 75, "A .lithe file", "Kotlin and HTML"),
		...labeled(202, 75, "Compiler", "plain Kotlin"),
		arrow([146, 107], [202, 107]),
		arrow([332, 107], [360, 107], [360, 52], [388, 52]),
		arrow([360, 107], [360, 162], [388, 162]),
		...labeled(388, 20, "JVM output", "an HTML writer"),
		...labeled(388, 130, "JS output", "the DOM", "lithe"),
		arrow([518, 52], [574, 52]),
		arrow([518, 162], [574, 162]),
		...labeled(574, 20, "index.html", "complete page"),
		...labeled(574, 130, "app.mjs", "only what it uses", "lithe"),
		words(388, 104, "Runs at build time, leaves out browser-only code", "small muted"),
		words(388, 214, "Runs in the browser, hydrates the nodes of the page", "small muted"),
	]),
);

const select = table.operations.find((operation) => operation.name === "select a row of 10k")!;
/** The tables round half up and `toFixed` rounds the binary value, which gives 2.0 for 2.05. */
const tenths = (values: number[]) => `${(Math.round(mean(values) * 10 + 1e-9) / 10).toFixed(1)} ms`;
/** A row of 24 rows of a list, the `lithe` ones being those whose binding runs. */
const cells = (y: number, running: (index: number) => boolean) =>
	Array.from({ length: 24 }, (_, index) => box(16 + index * 28, y, 20, 20, running(index) ? "lithe" : "quiet"));
await write(
	"selector",
	diagram("Selecting a row: Svelte and Solid run the binding of every row, Lithe runs the binding of the two rows that change", 720, 232, [
		words(16, 24, "Svelte and Solid: every row compares the selected id with its own", "title"),
		...cells(36, () => true),
		words(16, 82, `Selecting a row of 10,000 takes ${tenths(select.svelte)} on Svelte and ${tenths(select.solid)} on Solid`, "small muted"),
		words(16, 114, "Lithe: the compiler writes a selector, so only the old and the new selected row run", "title"),
		...cells(126, (index) => index === 6 || index === 15),
		words(16, 172, `Selecting a row of 10,000 takes ${tenths(select.lithe)} on Lithe`, "small muted"),
		box(16, 198, 14, 14, "lithe"),
		words(38, 210, "the binding of this row runs", "small muted"),
		box(246, 198, 14, 14),
		words(268, 210, "nothing runs", "small muted"),
	]),
);
