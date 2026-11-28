/**
 * Times what an edit costs and writes `results/rebuild.json`: `bun rebuild.ts <samples>`. It edits files of `todo` and `hello` and puts them back.
 *
 * - A production site build of `todo`, as the wall time of the command, with nothing changed and after an edit.
 * - The dev server, from the save of an edit to the event it sends, after 4 warm-up edits.
 * - First builds, in copies of the last commit that have no build cache, 3 of each: the production one as the wall time of the command, the dev
 *   server ones as the server reports them.
 */
import { existsSync, mkdtempSync, readFileSync, rmSync, unlinkSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { $ } from "bun";
import { machine } from "./chrome.ts";
import { kotlin, REPOSITORY } from "./repository.ts";
import { save, summary, type Summary } from "./stats.ts";

const samples = Number(process.argv[2] ?? 10);
const WARMUPS = 4;

type Edit = (original: string, index: number) => string;

function replace(marker: string, by: (index: number) => string): Edit {
	return (original, index) => {
		if (!original.includes(marker)) throw new Error(`no ${marker} to edit`);
		return original.replace(marker, by(index));
	};
}

const MARKUP = replace("<h1>Todos</h1>", (index) => `<h1>Todos ${index}</h1>`);

/** A file without content yet is created by the first edit and removed at the end. */
const SCENARIOS: Record<"todo" | "hello", { name: string; file: string; edit: Edit }[]> = {
	todo: [
		{ name: "text", file: "src/App.lithe", edit: MARKUP },
		{ name: "expression", file: "src/App.lithe", edit: replace("<h1>Todos</h1>", (index) => `<h1>Todos {todos.size + ${index}}</h1>`) },
		{ name: "script", file: "src/App.lithe", edit: replace('"data-mounted", "', (index) => `"data-mounted", "${index} `) },
		{ name: "style", file: "src/App.lithe", edit: (original, index) => replace("</style>", () => `\t.probe { order: ${index}; }\n</style>`)(original, index) },
		{ name: "resource", file: "resources/probe.css", edit: (_, index) => `body { order: ${index}; }\n` },
	],
	hello: [{ name: "kotlin", file: "src/Counter.kt", edit: (original, index) => `${original}\nprivate const val PROBE_${index} = ${index}\n` }],
};

const timed = async (block: () => Promise<unknown>) => {
	const start = performance.now();
	await block();
	return performance.now() - start;
};
const site = (folder?: string) => timed(() => kotlin(["run", "-m", "cli", "--", "examples/todo"], { folder }));

async function productionBuilds() {
	const file = join(REPOSITORY, "examples", "todo", "src", "App.lithe");
	const original = readFileSync(file, "utf8");
	const unchanged: number[] = [];
	const edited: number[] = [];
	try {
		await site();
		for (let index = 0; index < samples; index++) unchanged.push(await site());
		for (let index = 0; index < samples; index++) {
			writeFileSync(file, MARKUP(original, index));
			edited.push(await site());
		}
	} finally {
		writeFileSync(file, original);
	}
	return { unchanged: summary(unchanged), edited: summary(edited) };
}

/** Runs [use] with the dev server of `examples/<module>` in [folder], once its first build passed, and stops it. */
async function devServer<T>(folder: string, module: string, use: (url: string, firstBuild: number) => Promise<T>): Promise<T> {
	const port = 8000 + Math.floor(Math.random() * 1000);
	const wrapper = join(folder, process.platform === "win32" ? "kotlin.bat" : "kotlin");
	const server = Bun.spawn([wrapper, "run", "-m", "devserver", "--", "--module", `examples/${module}`, "--port", `${port}`], {
		cwd: folder,
		stdout: "pipe",
		stderr: "ignore",
	});
	let log = "";
	const drain = (async () => {
		const decoder = new TextDecoder();
		for await (const chunk of server.stdout) log += decoder.decode(chunk);
	})();
	try {
		const deadline = Date.now() + 240_000;
		let built: RegExpExecArray | null;
		while (!(built = /Build (ok|failed) in (\d+) ms/.exec(log))) {
			if (Date.now() > deadline) throw new Error(`the dev server didn't build ${module}:\n${log}`);
			await Bun.sleep(200);
		}
		if (built[1] !== "ok") throw new Error(log);
		return await use(`http://127.0.0.1:${port}/`, Number(built[2]));
	} finally {
		/** The wrapper starts the JVM as a child, so the whole tree is stopped. */
		if (process.platform === "win32") await $`taskkill /PID ${server.pid} /T /F`.quiet().nothrow();
		else server.kill();
		await drain.catch(() => {});
	}
}

async function edits(module: keyof typeof SCENARIOS) {
	return devServer(REPOSITORY, module, async (url) => {
		const events = (await fetch(`${url}__lithe/events`)).body!.getReader();
		const decoder = new TextDecoder();
		let text = "";
		/** The next event that ends a build, forgetting what came before it. */
		const next = async () => {
			for (;;) {
				const match = /event: (reload|css|build-error)\n/.exec(text);
				if (match) {
					if (match[1] === "build-error") throw new Error(text);
					text = "";
					return match[1]!;
				}
				const { value, done } = await events.read();
				if (done) throw new Error("the dev server closed the event stream");
				text += decoder.decode(value);
			}
		};
		const results: Record<string, Summary & { event: string }> = {};
		for (const { name, file, edit } of SCENARIOS[module]) {
			const path = join(REPOSITORY, "examples", module, file);
			const original = existsSync(path) ? readFileSync(path, "utf8") : null;
			try {
				if (original === null) {
					writeFileSync(path, edit("", 0));
					await next();
				}
				const times: number[] = [];
				let event = "";
				for (let index = 1; index <= samples + WARMUPS; index++) {
					await Bun.sleep(500);
					const time = await timed(async () => {
						writeFileSync(path, edit(original ?? "", index));
						event = await next();
					});
					if (index > WARMUPS) times.push(time);
				}
				results[name] = { event, ...summary(times) };
				console.log(module, name, results[name]);
			} finally {
				if (original === null) unlinkSync(path);
				else writeFileSync(path, original);
			}
			/** The build of the file put back isn't measured. */
			await next();
		}
		await events.cancel();
		return results;
	});
}

async function firstBuilds() {
	const production: number[] = [];
	const dev = { todo: [] as number[], hello: [] as number[] };
	for (let index = 0; index < 3; index++) {
		for (const kind of ["production", "todo", "hello"] as const) {
			const copy = mkdtempSync(join(tmpdir(), "lithe-first-build-"));
			await $`git archive --format=tar HEAD | tar -x -C ${copy.replaceAll("\\", "/")}`.cwd(REPOSITORY).quiet();
			/**
			 * The libraries a build compiles against are taken from the toolchain cache, which `build` fills. The tool is compiled ahead too, so its build
			 * isn't measured.
			 */
			await kotlin(["build", "-m", kind === "hello" ? "hello" : "todo", "-m", kind === "production" ? "cli" : "devserver"], { folder: copy });
			if (kind === "production") production.push(await site(copy));
			else dev[kind].push(await devServer(copy, kind, async (_, firstBuild) => firstBuild));
			rmSync(copy, { recursive: true, force: true, maxRetries: 10, retryDelay: 500 });
		}
	}
	return { production: summary(production), devTodo: summary(dev.todo), devHello: summary(dev.hello) };
}

const production = await productionBuilds();
console.log("production", production);
const dev = { ...(await edits("todo")), ...(await edits("hello")) };
const first = await firstBuilds();
console.log("first build", first);
await save("rebuild", { ...machine(), production, dev, first });
