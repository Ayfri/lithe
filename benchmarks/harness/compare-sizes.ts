/**
 * Prints, as Markdown, what a browser downloads of each example after a change against before it: `bun compare-sizes.ts <before.json> <after.json>`,
 * two files of `bun sizes.ts --examples`. A missing `before` prints the sizes alone. Sizes are in bytes with Brotli, which don't depend on the machine.
 */
import { existsSync, readFileSync } from "node:fs";

type Size = { brotli: number } | null;
type Example = { example: string; js: Size; css: Size; html: Size };

const [beforePath, afterPath] = process.argv.slice(2) as [string, string];
const read = (path: string) => new Map((JSON.parse(readFileSync(path, "utf8")) as Example[]).map((row) => [row.example, row]));
const before = existsSync(beforePath) ? read(beforePath) : null;
const after = read(afterPath);

const KINDS = ["js", "css", "html"] as const;
const bytes = (size: Size) => size?.brotli ?? 0;
const format = (value: number) => value.toLocaleString("en-US");
const cell = (now: number, then: number | undefined) => {
	if (then === undefined || then === now) return format(now);
	const delta = now - then;
	return `${format(now)} (**${delta > 0 ? "+" : ""}${format(delta)}**)`;
};
const row = ({ example, ...sizes }: Example) =>
	`| \`${example}\` | ${KINDS.map((kind) => cell(bytes(sizes[kind]), before && before.has(example) ? bytes(before.get(example)![kind]) : undefined)).join(" | ")} |`;
const changed = (example: Example) => before !== null && (!before.has(example.example) || KINDS.some((kind) => bytes(example[kind]) !== bytes(before.get(example.example)![kind])));

const HEADER = "| Example | JS | CSS | HTML |\n|---------|---:|----:|-----:|";
const rows = [...after.values()];
const differing = rows.filter(changed);
const removed = before ? [...before.keys()].filter((name) => !after.has(name)) : [];

const lines = ["### Client size of the examples", ""];
if (!before) lines.push("No measurement of the base commit to compare with. Bytes with Brotli:", "", HEADER, ...rows.map(row));
else if (differing.length === 0 && removed.length === 0) lines.push("No size changed.");
else {
	lines.push("Bytes with Brotli, with the change against the base commit:", "", HEADER, ...differing.map(row));
	if (removed.length > 0) lines.push("", `Removed: ${removed.map((name) => `\`${name}\``).join(", ")}.`);
}
if (before) lines.push("", "<details><summary>Every example</summary>", "", HEADER, ...rows.map(row), "", "</details>");
console.log(lines.join("\n"));
