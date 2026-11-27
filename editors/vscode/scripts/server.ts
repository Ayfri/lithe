/**
 * Packages the language server with the Kotlin toolchain and copies it into the extension. The editor runs the copy, so building the repository never
 * touches the jar of a running server.
 */
import { copyFile, mkdir, rename } from "node:fs/promises";
import { join } from "node:path";
import { $ } from "bun";

const extension = join(import.meta.dir, "..");
const repository = join(extension, "..", "..");
const wrapper = join(repository, process.platform === "win32" ? "kotlin.bat" : "kotlin");

await $`${wrapper} package -m lsp -f executable-jar`.cwd(repository);
await mkdir(join(extension, "server"), { recursive: true });
const installed = join(extension, "server", "lithe-lsp.jar");
const next = `${installed}.new`;
await copyFile(join(repository, "build", "tasks", "_lsp_executableJarJvm", "lsp-jvm-executable.jar"), next);
/**
 * A running server loads classes from its jar as it needs them, so writing over that file crashes it. Renaming the new jar onto it leaves the old file to
 * the running server, and fails on Windows, which keeps an open jar in place.
 */
await rename(next, installed).catch((cause) => {
	throw new Error("The jar is in use: stop the Lithe server in the editor, then run this again.", { cause });
});
