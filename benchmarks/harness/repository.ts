/** The repository and its toolchain wrapper, for the scripts that build with it. */
import { join, resolve } from "node:path";

export const REPOSITORY = resolve(import.meta.dirname, "..", "..");
const WRAPPER = join(REPOSITORY, process.platform === "win32" ? "kotlin.bat" : "kotlin");

/** Runs the wrapper in [folder] and gives what it prints, failing with it. */
export async function kotlin(args: string[], options: { folder?: string; env?: Record<string, string> } = {}): Promise<string> {
	const folder = options.folder ?? REPOSITORY;
	const wrapper = options.folder ? join(folder, process.platform === "win32" ? "kotlin.bat" : "kotlin") : WRAPPER;
	const run = Bun.spawn([wrapper, ...args], { cwd: folder, env: { ...process.env, ...options.env }, stdout: "pipe", stderr: "pipe" });
	const [out, errors, code] = await Promise.all([new Response(run.stdout).text(), new Response(run.stderr).text(), run.exited]);
	if (code !== 0) throw new Error(`kotlin ${args.join(" ")} failed with ${code}:\n${out}\n${errors}`);
	return out;
}
