/**
 * Builds the `.vsix` the Marketplace and Open VSX take: the server jar, the minified extension and the package. The files are copied into a folder of their own
 * first, so the package holds exactly this list, and the jar just built even while an editor runs the one of `server/` (Windows keeps a jar in use in place).
 * `vsce` runs with `--no-dependencies` because Bun already inlines `vscode-languageclient` into `dist/extension.js`, and without it `vsce` asks npm for the
 * dependency tree of a Bun project.
 */
import { copyFile, mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { $ } from "bun";

const extension = join(import.meta.dir, "..");
const repository = join(extension, "..", "..");
const wrapper = join(repository, process.platform === "win32" ? "kotlin.bat" : "kotlin");

await $`${wrapper} package -m lsp -f executable-jar`.cwd(repository);
await $`bun build src/extension.ts --target=node --format=cjs --external=vscode --minify --outdir=dist`.cwd(extension);

const staging = await mkdtemp(join(tmpdir(), "lithe-vsix-"));
try {
	const files: [from: string, to: string][] = [
		...["package.json", "README.md", "CHANGELOG.md", "icon.png", "language-configuration.json", "syntaxes/lithe.tmLanguage.json", "syntaxes/lithe-script.tmLanguage.json", "dist/extension.js"].map((file): [string, string] => [join(extension, file), file]),
		[join(repository, "LICENSE"), "LICENSE"],
		[join(repository, "build", "tasks", "_lsp_executableJarJvm", "lsp-jvm-executable.jar"), "server/lithe-lsp.jar"],
	];
	for (const [from, to] of files) {
		await mkdir(dirname(join(staging, to)), { recursive: true });
		await copyFile(from, join(staging, to));
	}
	/** Everything in the folder belongs in the package, which an empty `.vscodeignore` tells `vsce` instead of warning about its absence. */
	await writeFile(join(staging, ".vscodeignore"), "");
	await $`bunx @vscode/vsce package --no-dependencies --out ${join(extension, "lithe.vsix")}`.cwd(staging);
} finally {
	await rm(staging, { recursive: true, force: true });
}
