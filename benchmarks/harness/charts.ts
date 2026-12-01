/**
 * Draws the charts of the performance page of the website from `results/`: `bun charts.ts`. They are static SVG files, so every bar carries its value, and they follow
 * the color scheme of the system.
 */
import { join } from "node:path";
import type { Summary } from "./stats.ts";

/** A build keeps its color in every chart. The four pass the color blindness checks in this order, in light and dark. */
const SERIES = { lithe: "Lithe", svelte: "Svelte", solid: "Solid", compose: "Compose" } as const;
type Series = keyof typeof SERIES;

/**
 * The mark of each build, drawn next to its name: the logo of Lithe in its own colors, and the other marks in the color of the bars of their build. They are
 * read from the components of the website, `Logo.lithe` and `Brands.kt`, so the charts draw the marks the site shows.
 */
const components = join(import.meta.dirname, "..", "..", "examples", "website", "site", "src", "jsMain", "kotlin", "website", "components");
const [logo, brands] = await Promise.all([Bun.file(join(components, "Logo.lithe")).text(), Bun.file(join(components, "Brands.kt")).text()]);
const brand = (series: Series) => `<svg viewBox="0 0 24 24" fill="var(--${series})">${brands.match(new RegExp(`"${series}" to """(.*?)"""`))![1]}</svg>`;
const MARKS: Record<Series, string> = {
	lithe: `<svg viewBox="0 0 64 64">${logo.match(/<svg[^>]*>([\s\S]*?)<\/svg>/)![1].replace(/<\/?g[^>]*>/g, "").replace(/\s*\n\s*/g, "")}</svg>`,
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
			const build = row.bars.length === 1 && SERIES[row.bars[0].series] === row.label ? row.bars[0].series : null;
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

type Load = {
	builds: { build: Series; brotli: number }[];
	rows: { build: Series; throttle: number; script: Summary; ready: Summary; click: Summary }[];
};
type Table = { operations: ({ name: string } & Record<Series, number[]>)[] };
type Sizes = { examples: { example: string; js: { brotli: number } | null }[] };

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
		rows: localhost.builds.map(({ build, brotli }) => ({ label: SERIES[build], bars: [{ series: build, value: brotli, text: kilobytes(brotli) }] })),
	}]),
);

const loads = (title: string, load: Load, throttle: number, measure: "script" | "ready" | "click"): Panel => ({
	title,
	rows: load.rows.filter((row) => row.throttle === throttle).map((row) => ({
		label: SERIES[row.build],
		bars: [{ series: row.build, value: row[measure].median, text: milliseconds(row[measure].median) }],
	})),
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
