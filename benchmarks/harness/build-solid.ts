/** Builds the Solid versions of the `todo` and `table` pages, rendered on the server and hydrated like the Lithe ones, into `out/solid/<page>/site`. */
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import solid from "@solidjs/vite-plugin";
import { generateHydrationScript } from "@solidjs/web";
import { build, type InlineConfig } from "vite";
import { outputOf, writeSite } from "./site.ts";

for (const page of ["todo", "table"] as const) {
	const source = join(import.meta.dirname, "solid", page);
	const out = outputOf("solid", page);
	const common: InlineConfig = { configFile: false, root: source, plugins: [solid({ ssr: true })], logLevel: "warn" };
	await build({
		...common,
		build: {
			outDir: join(out, "client"),
			emptyOutDir: true,
			modulePreload: false,
			target: "es2022",
			rollupOptions: { input: join(source, "main.tsx"), output: { entryFileNames: "app.mjs", assetFileNames: "app.css" } },
		},
	});
	await build({ ...common, build: { ssr: join(source, "server.tsx"), outDir: join(out, "server"), emptyOutDir: true } });

	const { default: render } = (await import(pathToFileURL(join(out, "server", "server.js")).href)) as { default: () => string };
	/** The client reads the registry that this inline script sets up, hydration fails without it. */
	await writeSite("solid", page, { head: `${generateHydrationScript()}\n`, body: render() });
}
