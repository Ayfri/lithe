import { beforeAll, expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { INITIAL, parseRawGrammar, Registry, type IGrammar, type StateStack } from "vscode-textmate";
import { createOnigScanner, createOnigString, loadWASM } from "vscode-oniguruma";

/**
 * The grammars Lithe embeds are stubs that scope what the real Kotlin grammars of editors get wrong, so the tests check the layering of Lithe's grammar and
 * nothing of theirs: a soft keyword scoped wherever it stands, strings, and HTML tags.
 */
const STUBS: Record<string, object> = {
	"source.kotlin": {
		scopeName: "source.kotlin",
		patterns: [
			{ match: "\\b(val|var|fun|class|this|init)\\b", name: "storage.type.kotlin" },
			{ match: "\\b(data|open|private|value|const|override)\\b", name: "storage.modifier.kotlin" },
			{ match: "\\b(if|in|is|by|get|set|where)\\b", name: "keyword.control.kotlin" },
			{ match: "->|\\.", name: "keyword.operator.kotlin" },
			{ begin: "\"", end: "\"", name: "string.quoted.double.kotlin" },
		],
	},
	"text.html.derivative": {
		scopeName: "text.html.derivative",
		patterns: [{
			name: "meta.tag.html",
			begin: "(</?)([a-z][\\w-]*)",
			beginCaptures: { 1: { name: "punctuation.definition.tag.begin.html" }, 2: { name: "entity.name.tag.html" } },
			end: "/?>",
			patterns: [{ match: "on\\w+", name: "entity.other.attribute-name.html" }],
		}],
	},
	"source.css.scss": { scopeName: "source.css.scss", patterns: [] },
};

let grammar: IGrammar;
let script: IGrammar;

beforeAll(async () => {
	const wasm = readFileSync(join(import.meta.dir, "..", "node_modules", "vscode-oniguruma", "release", "onig.wasm"));
	await loadWASM(wasm.buffer as ArrayBuffer);
	const files: Record<string, string> = {
		"source.lithe": "lithe.tmLanguage.json",
		"source.lithe.script": "lithe-script.tmLanguage.json",
	};
	const registry = new Registry({
		onigLib: Promise.resolve({ createOnigScanner, createOnigString }),
		loadGrammar: async (scope) => {
			const file = files[scope];
			if (file) return parseRawGrammar(readFileSync(join(import.meta.dir, "..", "syntaxes", file), "utf8"), file);
			return scope in STUBS ? parseRawGrammar(JSON.stringify(STUBS[scope]), `${scope}.json`) : null;
		},
	});
	grammar = (await registry.loadGrammar("source.lithe"))!;
	script = (await registry.loadGrammar("source.lithe.script"))!;
});

/** The scopes of each token of [source], in the order they appear, with the offset where it starts. */
function tokens(source: string): { start: number; text: string; scopes: string }[] {
	let state: StateStack = INITIAL;
	let offset = 0;
	return source.split("\n").flatMap((line) => {
		const result = grammar.tokenizeLine(line, state);
		state = result.ruleStack;
		const start = offset;
		offset += line.length + 1;
		return result.tokens.map((token) => ({ start: start + token.startIndex, text: line.slice(token.startIndex, token.endIndex), scopes: token.scopes.slice(1).join(" ") }));
	});
}

/** The scopes of the token that holds the first occurrence of [text], at its start. */
function scopesOf(source: string, text: string): string {
	const at = source.indexOf(text);
	if (at < 0) throw new Error(`No "${text}" in ${JSON.stringify(source)}`);
	const all = tokens(source);
	return all.findLast((token) => token.start <= at)!.scopes;
}

/** The scopes of every occurrence of the word [text] in [source]. */
function everyScopes(source: string, text: string): string[] {
	return [...source.matchAll(new RegExp(`\\b${text}\\b`, "g"))].map((match) => tokens(source).findLast((token) => token.start <= match.index)!.scopes);
}

test("the condition of a @when branch is Kotlin, and the markup after its arrow is not", () => {
	const source = "@when (kind) {\n\tis Foo -> { <b>foo</b> }\n\t\"a\" -> <i>x</i>\n}";
	expect(scopesOf(source, "is")).toContain("meta.embedded.expression.lithe keyword.control.kotlin");
	expect(scopesOf(source, "Foo")).toContain("entity.name.type.lithe");
	expect(tokens(source).filter((token) => token.text === "->").every((token) => token.scopes.includes("keyword.operator.lithe"))).toBe(true);
	expect(scopesOf(source, "foo")).not.toContain("meta.embedded");
	expect(scopesOf(source, "b>foo")).toContain("entity.name.tag.html");
});

test("a @when without a subject has branches too", () => {
	expect(scopesOf("@when {\n\tx > 1 -> <b />\n}", "x")).toContain("meta.embedded.expression.lithe");
});

test("the content of @raw stays text, as a block and as an element", () => {
	expect(scopesOf("@raw {\n\t<p>{not code}</p>\n}", "not code")).toContain("meta.raw.lithe");
	expect(scopesOf("@raw {\n\t<p>{not code}</p>\n}", "not code")).not.toContain("meta.embedded");
	const element = "<pre @raw class=\"a\">{x}</pre>";
	expect(scopesOf(element, "{x}")).toContain("meta.raw.lithe");
	expect(scopesOf(element, "@raw")).toContain("keyword.control.lithe");
});

test("@fun and @catch take parameters like a Kotlin function", () => {
	const source = "@fun row(label: String, n: Int = 1) {";
	expect(scopesOf(source, "row")).toContain("entity.name.function.lithe");
	expect(scopesOf(source, "label")).toContain("variable.parameter.lithe");
	expect(scopesOf(source, "String")).toContain("entity.name.type.lithe");
	expect(scopesOf(source, "n: Int")).toContain("variable.parameter.lithe");
	expect(scopesOf("@catch (error, retry) {", "retry")).toContain("variable.parameter.lithe");
});

test("markup that takes parameters and an event handler that names its event color them as parameters", () => {
	expect(scopesOf("\t{ user ->\n\t\t<p />", "user")).toContain("variable.parameter.lithe");
	expect(scopesOf("@catch { error, retry -> <p />", "retry")).toContain("variable.parameter.lithe");
	expect(scopesOf("<li onclick { e -> pick(e) }>", "e ->")).toContain("variable.parameter.lithe");
	expect(scopesOf("<li onclick { e -> pick(e) }>", "pick")).toContain("entity.name.function.call.lithe");
});

test("the block of an event is Kotlin on elements and components, and no word of the text is an event", () => {
	for (const tag of ["li", "Item"]) {
		const source = `<${tag} onclick { pick(1) } class={on} onitem-picked {\n\tval a = { 1 }\n} id="x">{count}</${tag}>`;
		expect(scopesOf(source, "onclick")).toContain("entity.other.attribute-name.html");
		expect(scopesOf(source, "pick(")).toContain("meta.embedded.expression.lithe entity.name.function.call.lithe");
		expect(scopesOf(source, "onitem-picked")).toContain("entity.other.attribute-name.html");
		expect(scopesOf(source, "val a")).toContain("storage.type.kotlin");
		expect(scopesOf(source, "id=")).not.toContain("meta.embedded");
	}
	expect(scopesOf("<li onclick={e -> pick(e)}>", "e ->")).toContain("variable.parameter.lithe");
	expect(scopesOf("<p>go onwards {name}</p>", "onwards")).not.toContain("attribute-name");
});

test("a name before = in the parentheses of a header is a named argument", () => {
	expect(scopesOf("@for (item in items, key = item.id) {", "key")).toContain("variable.parameter.lithe");
	expect(scopesOf("@if (a == b) {", "a ==")).not.toContain("variable.parameter.lithe");
});

test("the braces of a block that share its line with content hold markup", () => {
	expect(scopesOf("@else { text }", "{")).toContain("punctuation.section.block.begin.lithe");
	expect(scopesOf("@if (ok) { text }", "text")).not.toContain("meta.embedded");
});

test("@val is Kotlin to the end of its line", () => {
	expect(scopesOf("@val total = count * 2", "count")).toContain("meta.embedded.expression.lithe");
});

test("a soft keyword is one only where it acts as one", () => {
	expect(scopesOf("@await (data) { <p /> }", "data")).not.toContain("storage.modifier");
	const script = "<script kotlin>\n\topen class Box(val data: String)\n\tval value = items.value\n\tvar a by state(0)\n</script>";
	expect(scopesOf(script, "open")).toContain("storage.modifier.kotlin");
	expect(everyScopes(script, "value").every((scopes) => !scopes.includes("storage.modifier"))).toBe(true);
	expect(scopesOf(script, "data:")).not.toContain("storage.modifier");
	expect(scopesOf(script, "by")).toContain("keyword.control.kotlin");
	expect(scopesOf("<script kotlin>\n\tval b = a.get(0) + c.in\n</script>", "get")).toContain("entity.name.function.call.lithe");
});

test("what silences a warning is an annotation", () => {
	for (const source of ["@Suppress(\"unused-prop\")\n<p>a</p>", "@file:Suppress(\"unused-prop\")\n<p>a</p>"]) {
		expect(scopesOf(source, "Suppress")).toContain("storage.type.annotation.lithe");
		expect(scopesOf(source, "unused-prop")).toContain("string.quoted.double.lithe");
		expect(scopesOf(source, "a</p>")).not.toContain("string");
	}
});

test("suspend is a keyword before a type and a lambda too", () => {
	const script = "<script kotlin>\n\tprop val load: suspend () -> String\n\tval again = suspend { load() }\n\tfun run(block: suspend () -> Unit, wait: (suspend () -> Unit)?) = 1\n\tprivate suspend fun save() = 1\n</script>";
	const scopes = everyScopes(script, "suspend");
	expect(scopes).toHaveLength(5);
	expect(scopes.every((scope) => scope.includes("storage.modifier.lithe") && !scope.includes("entity.name.function"))).toBe(true);
	expect(scopesOf("<script kotlin>\n\tval a = job.suspend()\n</script>", "suspend")).toContain("entity.name.function.call.lithe");
});

test("calls, infix functions, labels, constants, types and the it of a lambda have a scope of their own", () => {
	const script = "<script kotlin>\n\tval s = \"a\" to \"b\"\n\tconst val MAX_ITEMS = 1\n\teffect { list.map { it.id }; return@effect }\n\tfun <T> List<T>.pick(i: Int) = i\n</script>";
	expect(scopesOf(script, "to \"b")).toContain("entity.name.function.infix.lithe");
	expect(scopesOf(script, "MAX_ITEMS")).toContain("variable.other.constant.lithe");
	expect(scopesOf(script, "effect")).toContain("entity.name.function.call.lithe");
	expect(scopesOf(script, "map")).toContain("entity.name.function.call.lithe");
	expect(scopesOf(script, "it.id")).toContain("variable.parameter.it.lithe");
	expect(scopesOf(script, "@effect")).toContain("entity.name.label.lithe");
	expect(scopesOf(script, "pick")).toContain("entity.name.function.lithe");
	expect(scopesOf(script, "i: Int")).toContain("variable.parameter.lithe");
	expect(scopesOf("<script kotlin>\n\tprop val step: Int = 1\n</script>", "prop")).toContain("storage.modifier.lithe");
});

test("a component takes rest props and single quoted values with Kotlin in braces", () => {
	const source = "<Table *rows={rows} title='x {count}'>";
	expect(scopesOf(source, "*rows")).toContain("entity.other.attribute-name.html");
	expect(scopesOf(source, "count")).toContain("meta.embedded.expression.lithe");
	expect(scopesOf(source, "x ")).toContain("string.quoted.single.html");
});

test("a code block of a hover has the Kotlin grammar and what Lithe adds to it", () => {
	const line = "var total by derived { items.map { it.price } } // data";
	const { tokens: found } = script.tokenizeLine(line, INITIAL);
	const scopesAt = (text: string) => found.find((token) => token.startIndex <= line.indexOf(text) && token.endIndex > line.indexOf(text))!.scopes.join(" ");
	expect(scopesAt("var")).toContain("storage.type.kotlin");
	expect(scopesAt("derived")).toContain("entity.name.function.call.lithe");
	expect(scopesAt("map")).toContain("entity.name.function.call.lithe");
	expect(scopesAt("it.price")).toContain("variable.parameter.it.lithe");
	/** A comment keeps its text, whatever it names. */
	expect(scopesAt("data")).not.toContain("storage.modifier");
});
