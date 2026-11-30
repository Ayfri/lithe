import { execFile } from "node:child_process";
import { readdir, readFile } from "node:fs/promises";
import { homedir } from "node:os";
import { dirname, isAbsolute, join } from "node:path";
import { promisify } from "node:util";

/** The server jar is compiled for Java 17. An older JDK stops at its first class, with an error that doesn't say the version is the problem. */
export const MINIMUM_JAVA = 17;

const run = promisify(execFile);

/** The major version in the output of `java -version`: `"17.0.2"` is 17, `"1.8.0_512"` is 8 and `"26-ea"` is 26. Null when there is none. */
export function parseJavaVersion(output: string): number | null {
	const match = /version "(\d+)(?:\.(\d+))?/.exec(output);
	if (!match) return null;
	const major = Number(match[1]);
	return major === 1 ? Number(match[2]) : major;
}

/**
 * The major version of the `java` at [command], null when it doesn't run. A JDK says its version in the `release` file of its home, which is read in
 * under a millisecond where `java -version` starts a JVM for about 100 ms. `java -version` writes to the error output.
 */
async function javaVersion(command: string): Promise<number | null> {
	const release = isAbsolute(command) ? await readFile(join(dirname(command), "..", "release"), "utf8").catch(() => undefined) : undefined;
	const written = release && /^JAVA_VERSION="([^"]+)"/m.exec(release)?.[1];
	if (written) return parseJavaVersion(`version "${written}"`);
	try {
		const { stderr, stdout } = await run(command, ["-version"], { timeout: 10_000 });
		return parseJavaVersion(`${stderr}${stdout}`);
	} catch {
		return null;
	}
}

/** The folders of the JDKs a machine commonly has: the ones IntelliJ downloads, SDKMAN, the system ones. Newest first. */
async function installedJdks(): Promise<string[]> {
	const roots = [
		join(homedir(), ".jdks"),
		join(homedir(), ".sdkman", "candidates", "java"),
		"/usr/lib/jvm",
		"/Library/Java/JavaVirtualMachines",
		...["Java", "Eclipse Adoptium", "Zulu", "Microsoft", "Amazon Corretto", "BellSoft"].map((vendor) => join(process.env.ProgramFiles ?? "C:\\Program Files", vendor)),
	];
	const homes = await Promise.all(
		roots.map(async (root) => {
			const names = await readdir(root).catch(() => []);
			/** The JDKs of macOS keep their home one level down. */
			return names.sort().reverse().map((name) => (root.startsWith("/Library") ? join(root, name, "Contents", "Home") : join(root, name)));
		}),
	);
	return homes.flat();
}

export type FoundJava = {
	/** The command that runs it, null when no JDK of the minimum version was found. */
	command: string | null;
	/** What the places that were asked first hold, to tell the user why they weren't taken. */
	tried: string[];
};

/**
 * The `java` that runs the server: the setting `lithe.javaHome`, `JAVA_HOME`, the `PATH`, the JDK of the Java extension, then the JDKs installed on the
 * machine. The first of version 17 or newer wins.
 */
export async function findJava(configured: string | undefined, javaExtension: string | undefined): Promise<FoundJava> {
	const executable = (home: string) => join(home, "bin", process.platform === "win32" ? "java.exe" : "java");
	const candidates: [string, string][] = [];
	if (configured) candidates.push(["The setting `lithe.javaHome`", executable(configured)]);
	if (process.env.JAVA_HOME) candidates.push(["`JAVA_HOME`", executable(process.env.JAVA_HOME)]);
	candidates.push(["`java` of the `PATH`", "java"]);
	if (javaExtension) candidates.push(["The JDK of the Java extension", executable(javaExtension)]);
	const tried: string[] = [];
	for (const [label, command] of candidates) {
		const version = await javaVersion(command);
		if (version !== null && version >= MINIMUM_JAVA) return { command, tried };
		tried.push(version === null ? `${label} doesn't run.` : `${label} is Java ${version}.`);
	}
	for (const home of await installedJdks()) {
		const command = executable(home);
		const version = await javaVersion(command);
		if (version !== null && version >= MINIMUM_JAVA) return { command, tried };
	}
	tried.push("Set `lithe.javaHome` to the folder of one.");
	return { command: null, tried };
}
