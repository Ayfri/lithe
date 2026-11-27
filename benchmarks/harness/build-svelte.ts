/** Builds the Svelte versions of the `todo` and `table` pages, pre-rendered like the Lithe ones, into `out/<page>/site`. */
import { existsSync } from "node:fs";
import { copyFile, mkdir, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import { svelte } from "@sveltejs/vite-plugin-svelte";
import { build, type InlineConfig } from "vite";

type Rendered = { head: string; body: string };

for (const page of ["todo", "table"] as const) {
	const source = join(import.meta.dirname, "svelte", page);
	const out = join(import.meta.dirname, "out", page);
	const common: InlineConfig = { configFile: false, root: source, plugins: [svelte({ configFile: false })], logLevel: "warn" };
	await build({
		...common,
		build: {
			outDir: join(out, "client"),
			emptyOutDir: true,
			modulePreload: false,
			target: "es2022",
			rollupOptions: { input: join(source, "main.js"), output: { entryFileNames: "app.mjs", assetFileNames: "app.css" } },
		},
	});
	await build({ ...common, build: { ssr: join(source, "server.js"), outDir: join(out, "server"), emptyOutDir: true } });

	const { default: render } = (await import(pathToFileURL(join(out, "server", "server.js")).href)) as { default: () => Rendered };
	const { head, body } = render();
	const site = join(out, "site");
	await mkdir(site, { recursive: true });
	await copyFile(join(out, "client", "app.mjs"), join(site, "app.mjs"));
	const styled = existsSync(join(out, "client", "app.css"));
	if (styled) await copyFile(join(out, "client", "app.css"), join(site, "app.css"));
	const links = `${styled ? '<link rel="stylesheet" href="app.css">\n' : ""}<script type="module" src="app.mjs"></script>`;
	await writeFile(
		join(site, "index.html"),
		`<!doctype html>\n<html lang="en">\n<head>\n<meta charset="utf-8">\n<title>Svelte - ${page}</title>\n${head}${links}\n</head>\n<body>\n<main id="app">${body}</main>\n</body>\n</html>\n`,
	);
	console.log(site);
}
