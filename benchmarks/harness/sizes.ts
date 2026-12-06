/**
 * Builds the site of every example and writes the size of what a browser downloads to `results/sizes.json`, with the `todo` page next to its versions in
 * other libraries: `bun run svelte && bun run solid && bun run compose-html && bun sizes.ts`. `bun sizes.ts --examples` measures the examples alone into
 * `out/sizes-examples.json`, which the `Sizes` workflow compares between two commits with `compare-sizes.ts`.
 */
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { brotliCompressSync, constants, gzipSync } from "node:zlib";
import { machine } from "./chrome.ts";
import { kotlin, REPOSITORY } from "./repository.ts";
import { save } from "./stats.ts";

const examples = [...readdirSync(join(REPOSITORY, "examples", "features")).map((name) => `examples/features/${name}`), "examples/todo", "examples/tasks"];

const size = (path: string) => {
	if (!existsSync(path)) return null;
	const data = readFileSync(path);
	return {
		raw: data.length,
		gzip: gzipSync(data, { level: 9 }).length,
		brotli: brotliCompressSync(data, { params: { [constants.BROTLI_PARAM_QUALITY]: 11 } }).length,
	};
};

const results: object[] = [];
for (const example of examples) {
	const name = example.split("/").at(-1)!;
	await kotlin(["run", "-m", "cli", "--", example]);
	const dist = join(REPOSITORY, "build", "lithe", name, "dist");
	const row = { example: name, js: size(join(dist, "app.mjs")), css: size(join(dist, "app.css")), html: size(join(dist, "index.html"))! };
	console.log(`${name}: js ${row.js?.brotli ?? 0} B, css ${row.css?.brotli ?? 0} B, html ${row.html.brotli} B (Brotli)`);
	results.push(row);
}
if (process.argv[2] === "--examples") {
	await Bun.write(join(import.meta.dirname, "out", "sizes-examples.json"), JSON.stringify(results, null, "\t"));
	process.exit();
}

/**
 * Sizes don't depend on the load of the machine, so they are measured apart from the page loads. `compose` is the page with Compose HTML alone, and
 * `compose-runtime` the reference build of the page on a runtime made with Compose, which the repository holds built.
 */
const pages = {
	lithe: join(REPOSITORY, "build", "lithe", "todo", "dist"),
	svelte: join(import.meta.dirname, "out", "svelte", "todo", "site"),
	solid: join(import.meta.dirname, "out", "solid", "todo", "site"),
	compose: join(import.meta.dirname, "out", "compose-html", "todo", "site"),
	"compose-runtime": join(import.meta.dirname, "compose"),
};
const todo = Object.entries(pages).map(([build, folder]) => {
	const js = size(join(folder, "app.mjs"));
	if (!js) throw new Error(`no app.mjs in ${folder}, run bun run svelte, bun run solid and bun run compose-html first`);
	console.log(`todo with ${build}: js ${js.raw} B, ${js.gzip} B with gzip, ${js.brotli} B with Brotli`);
	return { build, js, css: size(join(folder, "app.css")), html: size(join(folder, "index.html"))! };
});
await save("sizes", { ...machine(), examples: results, todo });
