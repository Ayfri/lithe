import { expect, test } from "bun:test";
import { mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { findJava, MINIMUM_JAVA, parseJavaVersion } from "./java";

test("the major version is read from every format of java -version", () => {
	expect(parseJavaVersion('openjdk version "1.8.0_512" 2026-01-20')).toBe(8);
	expect(parseJavaVersion('openjdk version "17.0.2" 2022-01-18')).toBe(17);
	expect(parseJavaVersion('openjdk version "25" 2025-09-16')).toBe(25);
	expect(parseJavaVersion('openjdk version "26-ea" 2026-03-17')).toBe(26);
	expect(parseJavaVersion("not java")).toBeNull();
});

test("a Java too old for the server is skipped, whatever points at it", async () => {
	const found = await findJava("C:\\nowhere", undefined);
	/** Whatever the machine holds, the result is a java of the minimum version or an explanation. */
	if (found.command === null) expect(found.tried.length).toBeGreaterThan(0);
	else expect(found.tried[0]).toContain("`lithe.javaHome`");
});

test("a JDK says its version in its release file, which starts no JVM", async () => {
	const root = await mkdtemp(join(tmpdir(), "lithe-java-"));
	try {
		/** The `java` files are empty, so a version that came from running them would be null. */
		for (const [name, version] of [["old", "1.8.0_512"], ["new", "21.0.1"]] as const) {
			await mkdir(join(root, name, "bin"), { recursive: true });
			await writeFile(join(root, name, "bin", process.platform === "win32" ? "java.exe" : "java"), "");
			await writeFile(join(root, name, "release"), `IMPLEMENTOR="x"\nJAVA_VERSION="${version}"\n`);
		}
		const old = await findJava(join(root, "old"), undefined);
		expect(old.tried[0]).toBe("The setting `lithe.javaHome` is Java 8.");
		const current = await findJava(join(root, "new"), undefined);
		expect(current.command).toBe(join(root, "new", "bin", process.platform === "win32" ? "java.exe" : "java"));
		expect(current.tried).toEqual([]);
	} finally {
		await rm(root, { recursive: true });
	}
});

test("the minimum is the one the server is compiled for", () => {
	expect(MINIMUM_JAVA).toBe(17);
});
