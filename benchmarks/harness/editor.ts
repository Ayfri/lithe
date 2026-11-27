/**
 * Times the language server like an editor would see it and writes `results/editor.json`: `bun editor.ts <samples> <java>...`, each `java` an
 * executable. The jar comes from `kotlin package -m lsp -f executable-jar`. With `IDE_HOME`, the folder of a JetBrains IDE, the server reads its
 * documentation.
 *
 * - On the `components` example: the start of the server, its first errors, then errors, completion and highlighting after a change.
 * - With the whole repository open, on `App.lithe` of `components` and `tasks`: every request an editor makes again after a change.
 */
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import { machine } from "./chrome.ts";
import { kotlin, REPOSITORY } from "./repository.ts";
import { save, summary } from "./stats.ts";

const [count, ...javas] = process.argv.slice(2);
const samples = Number(count);
if (!Number.isInteger(samples) || javas.length === 0) throw new Error("usage: bun editor.ts <samples> <java>...");

await kotlin(["package", "-m", "lsp", "-f", "executable-jar"]);
const jar = join(REPOSITORY, "build", "tasks", "_lsp_executableJarJvm", "lsp-jvm-executable.jar");

type Message = { id?: number; method?: string; result?: unknown; error?: { message: string } };

/** A running server and the component it is asked about. */
class Server {
	#buffer = Buffer.alloc(0);
	#id = 0;
	#version = 1;
	readonly uri: string;
	readonly text: string;
	private readonly process;
	private readonly reader;

	constructor(java: string, example: string) {
		const file = join(REPOSITORY, "examples", example, "src", "App.lithe");
		this.uri = pathToFileURL(file).href;
		this.text = readFileSync(file, "utf8").replaceAll("\r\n", "\n");
		this.process = Bun.spawn([java, "-jar", jar, "--stdio"], { stdin: "pipe", stdout: "pipe", stderr: "inherit" });
		this.reader = this.process.stdout.getReader();
	}

	send(message: object) {
		const body = Buffer.from(JSON.stringify({ jsonrpc: "2.0", ...message }));
		this.process.stdin.write(`Content-Length: ${body.length}\r\n\r\n`);
		this.process.stdin.write(body);
		this.process.stdin.flush();
	}

	/** The next message, after answering what the server asks for itself. */
	async read(): Promise<Message> {
		for (;;) {
			const end = this.#buffer.indexOf("\r\n\r\n");
			const length = end < 0 ? Infinity : Number(/Content-Length: (\d+)/.exec(this.#buffer.subarray(0, end).toString())![1]);
			if (end >= 0 && this.#buffer.length >= end + 4 + length) {
				const message = JSON.parse(this.#buffer.subarray(end + 4, end + 4 + length).toString()) as Message;
				this.#buffer = this.#buffer.subarray(end + 4 + length);
				if (message.method === undefined || message.id === undefined) return message;
				this.send({ id: message.id, result: null });
				continue;
			}
			const { value, done } = await this.reader.read();
			if (done) throw new Error("the server closed its output");
			this.#buffer = Buffer.concat([this.#buffer, value]);
		}
	}

	async request<T = unknown>(method: string, params: object | null): Promise<T> {
		const id = ++this.#id;
		this.send({ id, method, params });
		let message = await this.read();
		while (message.id !== id) message = await this.read();
		if (message.error) throw new Error(`${method}: ${message.error.message}`);
		return message.result as T;
	}

	initialize(params: object) {
		const ideHome = process.env.IDE_HOME;
		return this.request("initialize", { ...params, ...(ideHome && { initializationOptions: { ideHome } }) });
	}

	open() {
		this.send({ method: "textDocument/didOpen", params: { textDocument: { uri: this.uri, languageId: "lithe", version: 1, text: this.text } } });
	}

	change() {
		const version = ++this.#version;
		this.send({
			method: "textDocument/didChange",
			params: { textDocument: { uri: this.uri, version }, contentChanges: [{ text: `${this.text}<p>${version}</p>\n` }] },
		});
	}

	async diagnostics() {
		let message = await this.read();
		while (message.method !== "textDocument/publishDiagnostics") message = await this.read();
	}

	async stop() {
		await this.request("shutdown", null);
		this.send({ method: "exit" });
		await this.process.exited;
	}
}

const timed = async (block: () => Promise<unknown>) => {
	const start = performance.now();
	await block();
	return performance.now() - start;
};

/** The first half of the runs warms the JVM up. */
async function warm(run: () => Promise<void>, measured: () => Promise<void>) {
	for (let index = 0; index < samples; index++) await run();
	for (let index = 0; index < samples; index++) await measured();
}

async function requests(java: string) {
	const started = performance.now();
	const server = new Server(java, join("features", "components"));
	await server.initialize({ capabilities: {} });
	const ready = performance.now() - started;
	const first = await timed(() => {
		server.open();
		return server.diagnostics();
	});
	const line = server.text.split("\n").findIndex((content) => content.startsWith('<Button label="Save"'));
	const position = { line, character: "<Button ".length };
	const textDocument = { uri: server.uri };
	const times = { diagnostics: [] as number[], completion: [] as number[], highlighting: [] as number[] };
	const round = async () => ({
		diagnostics: await timed(() => {
			server.change();
			return server.diagnostics();
		}),
		completion: await timed(() => server.request("textDocument/completion", { textDocument, position })),
		highlighting: await timed(() => server.request("textDocument/semanticTokens/full", { textDocument })),
	});
	await warm(async () => void (await round()), async () => {
		const found = await round();
		times.diagnostics.push(found.diagnostics);
		times.completion.push(found.completion);
		times.highlighting.push(found.highlighting);
	});
	await server.stop();
	return { ready, first, ...times };
}

/** Everything an editor that pulls diagnostics asks for again after a change, with the whole repository open. */
async function everything(java: string, example: string) {
	const server = new Server(java, example);
	await server.initialize({ rootUri: pathToFileURL(REPOSITORY).href, capabilities: { textDocument: { diagnostic: {} } } });
	server.send({ method: "initialized", params: {} });
	server.open();
	const textDocument = { uri: server.uri };
	const range = { start: { line: 0, character: 0 }, end: { line: server.text.split("\n").length, character: 0 } };
	const round = async () => {
		server.change();
		const report = await server.request<{ items: object[] }>("textDocument/diagnostic", { textDocument });
		await server.request("textDocument/semanticTokens/full", { textDocument });
		await server.request("textDocument/inlayHint", { textDocument, range });
		await server.request("textDocument/documentSymbol", { textDocument });
		await server.request("textDocument/foldingRange", { textDocument });
		await server.request("textDocument/documentColor", { textDocument });
		await server.request("textDocument/codeAction", { textDocument, range, context: { diagnostics: report.items } });
		for (const lens of await server.request<object[]>("textDocument/codeLens", { textDocument })) await server.request("codeLens/resolve", lens);
	};
	const times: number[] = [];
	await warm(round, async () => void times.push(await timed(round)));
	await server.stop();
	return times;
}

/** Two starts per Java, taking turns: `ready` and `first` are cold, the rest is warm. */
const runs = new Map(javas.map((java) => [java, [] as Awaited<ReturnType<typeof requests>>[]]));
for (let round = 0; round < 2; round++) for (const java of javas) runs.get(java)!.push(await requests(java));

const results = [];
for (const [java, both] of runs) {
	results.push({
		java: Bun.spawnSync([java, "-version"]).stderr.toString().split("\n")[0]!.trim(),
		ready: summary(both.map((run) => run.ready)),
		first: summary(both.map((run) => run.first)),
		diagnostics: summary(both.flatMap((run) => run.diagnostics)),
		completion: summary(both.flatMap((run) => run.completion)),
		highlighting: summary(both.flatMap((run) => run.highlighting)),
		everything: {
			components: summary(await everything(java, join("features", "components"))),
			tasks: summary(await everything(java, "tasks")),
		},
	});
}
console.log(results);
await save("editor", { ...machine(), ideDocumentation: process.env.IDE_HOME !== undefined, results });
