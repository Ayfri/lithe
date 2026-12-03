/**
 * Builds the `todo` page written with Compose HTML alone (`benchmarks/todo-compose-html`) into `out/compose-html/todo/site`: the production link of
 * Gradle with the flags of a Lithe site build, then the steps of `Esbuild.kt` of the repository, the unused property objects stripped from each module
 * and the same esbuild with the same flags. `JAVA_HOME` names a JDK 17 or newer, which Gradle runs on.
 */
import { cpSync, mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { REPOSITORY } from "./repository.ts";

const project = join(REPOSITORY, "benchmarks", "todo-compose-html");
const out = join(import.meta.dirname, "out", "compose-html", "todo");

const gradle = Bun.spawn([join(project, process.platform === "win32" ? "gradlew.bat" : "gradlew"), "compileProductionExecutableKotlinJs", "--console=plain", "-q"], {
	cwd: project,
	stdout: "inherit",
	stderr: "inherit",
});
if ((await gradle.exited) !== 0) throw new Error("the Gradle build of the Compose HTML page failed");

/** `UNUSED_DELEGATE_REFERENCE` of `Esbuild.kt`. */
const UNUSED_DELEGATE_REFERENCE = /^\s*getLocalDelegateReference\('[^'\n]*', [\w$]+, (?:true|false)\);\n/gm;
const linked = join(project, "build", "compileSync", "js", "main", "productionExecutable", "kotlin");
const modules = join(out, "modules");
rmSync(out, { recursive: true, force: true });
mkdirSync(modules, { recursive: true });
for (const file of readdirSync(linked).filter((name) => name.endsWith(".mjs"))) {
	writeFileSync(join(modules, file), readFileSync(join(linked, file), "utf8").replace(UNUSED_DELEGATE_REFERENCE, ""));
}

const site = join(out, "site");
mkdirSync(site, { recursive: true });
/** `FLAGS` of `Esbuild.kt`, on the esbuild version it pins. */
const esbuild = Bun.spawn(
	[
		join(import.meta.dirname, "node_modules", ".bin", process.platform === "win32" ? "esbuild.exe" : "esbuild"),
		join(modules, "todo-compose-html.mjs"),
		`--outfile=${join(site, "app.mjs")}`,
		"--bundle", "--format=esm", "--minify", "--target=es2022", "--mangle-props=_k\\$$", "--legal-comments=none", "--charset=utf8", "--log-level=warning",
	],
	{ stdout: "inherit", stderr: "inherit" },
);
if ((await esbuild.exited) !== 0) throw new Error("esbuild failed on the Compose HTML page");
cpSync(join(project, "src", "jsMain", "resources"), site, { recursive: true });
console.log(site);
