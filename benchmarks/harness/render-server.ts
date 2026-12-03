/**
 * Serves the table page of [library] rendered on each request by its server build (`bun run svelte` or `bun run solid` writes it), into the document
 * `site.ts` writes: `bun render-server.ts <svelte|solid> <port>`. It runs in its own process, so the load of `render.ts` doesn't share its thread.
 */
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import { generateHydrationScript } from "@solidjs/web";
import { outputOf } from "./site.ts";

const [library, port] = process.argv.slice(2) as ["svelte" | "solid", string];
const server = join(outputOf(library, "table"), "server", "server.js");
const { default: render } = (await import(pathToFileURL(server).href)) as { default: () => string | { head: string; body: string } };
const page = (head: string, body: string) =>
	`<!doctype html>\n<html lang="en">\n<head>\n<meta charset="utf-8">\n<title>${library} - table</title>\n${head}<link rel="stylesheet" href="app.css">\n<script type="module" src="app.mjs"></script>\n</head>\n<body>\n<main id="app">${body}</main>\n</body>\n</html>\n`;
/** Solid's client reads the registry that its inline script sets up, as in `build-solid.ts`. */
const hydration = library === "solid" ? `${generateHydrationScript()}\n` : "";

Bun.serve({
	hostname: "127.0.0.1",
	port: Number(port),
	fetch() {
		const rendered = render();
		const html = typeof rendered === "string" ? page(hydration, rendered) : page(rendered.head, rendered.body);
		return new Response(html, { headers: { "content-type": "text/html; charset=utf-8" } });
	},
});
console.log(`ready on ${port}`);
