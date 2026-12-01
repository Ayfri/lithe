/** Builds the Svelte versions of the `todo` and `table` pages, pre-rendered like the Lithe ones, into `out/svelte/<page>/site`. */
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import { svelte } from "@sveltejs/vite-plugin-svelte";
import { build, type InlineConfig } from "vite";
import { outputOf, writeSite } from "./site.ts";

type Rendered = { head: string; body: string };

for (const page of ["todo", "table"] as const) {
	const source = join(import.meta.dirname, "svelte", page);
	const out = outputOf("svelte", page);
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
	await writeSite("svelte", page, render());
}
