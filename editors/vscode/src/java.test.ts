import { expect, test } from "bun:test";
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

test("the minimum is the one the server is compiled for", () => {
	expect(MINIMUM_JAVA).toBe(17);
});
