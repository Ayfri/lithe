/** The pre-rendered sites of the pages written with the other libraries, which `build-svelte.ts` and `build-solid.ts` write. */
import { existsSync } from "node:fs";
import { copyFile, mkdir, writeFile } from "node:fs/promises";
import { join } from "node:path";

const LIBRARIES = { svelte: "Svelte", solid: "Solid" } as const;
export type Library = keyof typeof LIBRARIES;

/** Where the pages of [library] are built: `out/<library>/<page>`, holding `client`, `server` and the `site` to serve. */
export const outputOf = (library: Library, page: string) => join(import.meta.dirname, "out", library, page);

/** Writes `out/<library>/<page>/site`: the client built into `client`, and an `index.html` that holds the [head] and [body] the server render gave. */
export async function writeSite(library: Library, page: string, rendered: { head: string; body: string }) {
	const out = outputOf(library, page);
	const site = join(out, "site");
	await mkdir(site, { recursive: true });
	await copyFile(join(out, "client", "app.mjs"), join(site, "app.mjs"));
	const styled = existsSync(join(out, "client", "app.css"));
	if (styled) await copyFile(join(out, "client", "app.css"), join(site, "app.css"));
	const links = `${styled ? '<link rel="stylesheet" href="app.css">\n' : ""}<script type="module" src="app.mjs"></script>`;
	await writeFile(
		join(site, "index.html"),
		`<!doctype html>\n<html lang="en">\n<head>\n<meta charset="utf-8">\n<title>${LIBRARIES[library]} - ${page}</title>\n${rendered.head}${links}\n</head>\n<body>\n<main id="app">${rendered.body}</main>\n</body>\n</html>\n`,
	);
	console.log(site);
}
