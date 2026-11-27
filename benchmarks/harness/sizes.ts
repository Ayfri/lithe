/** Builds the site of every example and writes the size of what a browser downloads to `results/sizes.json`: `bun sizes.ts`. */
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
await save("sizes", { ...machine(), examples: results });
