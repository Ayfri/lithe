import { expect, test } from "bun:test";
import { declaredType, INFERRED } from "./kotlin";

test("the type comes from the declaration a hover writes", () => {
	expect(declaredType("```kotlin\nval parity: String\n```", "parity")).toBe("String");
	expect(declaredType("```kotlin\nlocal final val doubled: Int by derived\n```", "doubled")).toBe("Int");
	expect(declaredType("```kotlin\nvar items: List<Pair<String, Int>>\n```\nThe items.", "items")).toBe("List<Pair<String, Int>>");
	expect(declaredType("```kotlin\nval other: Int\n```", "parity")).toBeUndefined();
	expect(declaredType("fun derived(compute: () -> T): Derived<T>", "derived")).toBeUndefined();
	/** A function where the type would be isn't one. */
	expect(declaredType("```kotlin\nvar count: getValue by state(0)\n```", "count")).toBeUndefined();
	expect(declaredType("```kotlin\nval label: kotlin.String?\n```", "label")).toBe("kotlin.String?");
	expect(declaredType("```kotlin\nval save: () -> Unit\n```", "save")).toBe("() -> Unit");
});

test("the declarations whose type Kotlin infers are found", () => {
	const text = "\tvar count by state(0)\n\tval parity by derived { count % 2 }\n\tval label = \"a\"\n\tprop val size: Int";
	expect([...text.matchAll(INFERRED)].map((match) => match[1])).toEqual(["count", "parity"]);
});
