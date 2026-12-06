/** A headless Chrome driven through the DevTools protocol. `CHROME` sets the path of the browser. */
import { execFileSync } from "node:child_process";
import { existsSync, mkdtempSync, readFileSync } from "node:fs";
import { cpus, tmpdir, totalmem } from "node:os";
import { join } from "node:path";

const EXECUTABLE = process.env.CHROME ?? [
	"C:/Program Files/Google/Chrome/Application/chrome.exe",
	"/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
	"/usr/bin/google-chrome",
].find(existsSync);

type Params = Record<string, unknown>;
type Reply = { id?: number; sessionId?: string; method?: string; params?: Params; result?: Params; error?: unknown };

export type Network = { latency: number; downloadThroughput: number; uploadThroughput: number };

export class Chrome {
	#id = 0;
	#pending = new Map<number, { resolve: (result: Params) => void; reject: (error: Error) => void }>();
	#listeners = new Map<string, () => void>();

	private constructor(private readonly socket: WebSocket, private readonly process: Bun.Subprocess) {
		socket.onmessage = ({ data }) => {
			const message = JSON.parse(String(data)) as Reply;
			if (message.id === undefined) return this.#listeners.get(`${message.sessionId}:${message.method}`)?.();
			const waiting = this.#pending.get(message.id);
			this.#pending.delete(message.id);
			if (message.error) waiting?.reject(new Error(JSON.stringify(message.error)));
			else waiting?.resolve(message.result ?? {});
		};
	}

	static async launch(): Promise<Chrome> {
		if (!EXECUTABLE) throw new Error("no Chrome found, set CHROME to its path");
		const profile = mkdtempSync(join(tmpdir(), "lithe-benchmark-"));
		/** What Chrome prints goes to a file, read when it exits before it listens: a pipe nobody reads would block it once full. */
		const log = join(profile, "chrome.log");
		const process = Bun.spawn([EXECUTABLE, "--headless=new", "--remote-debugging-port=0", `--user-data-dir=${profile}`, "--no-first-run", "about:blank"], {
			stdout: "ignore",
			stderr: Bun.file(log),
		});
		const portFile = join(profile, "DevToolsActivePort");
		while (!existsSync(portFile) || !readFileSync(portFile, "utf8").includes("\n")) {
			if (process.exitCode !== null) throw new Error(`Chrome exited with ${process.exitCode}:\n${readFileSync(log, "utf8")}`);
			await Bun.sleep(50);
		}
		const [port, path] = readFileSync(portFile, "utf8").split("\n");
		const socket = new WebSocket(`ws://127.0.0.1:${port}${path}`);
		await new Promise((done) => (socket.onopen = done));
		return new Chrome(socket, process);
	}

	send(method: string, params: Params = {}, sessionId?: string): Promise<Params> {
		return new Promise((resolve, reject) => {
			this.#pending.set(++this.#id, { resolve, reject });
			this.socket.send(JSON.stringify({ id: this.#id, method, params, sessionId }));
		});
	}

	/** Loads [url] in a new browser context, without HTTP or code cache, runs [block] and drops the context. */
	async page<T>(url: string, options: { throttle: number; network?: Network; script: string }, block: (evaluate: <R>(expression: string) => Promise<R>) => Promise<T>): Promise<T> {
		const { browserContextId } = await this.send("Target.createBrowserContext");
		const { targetId } = await this.send("Target.createTarget", { url: "about:blank", browserContextId });
		const { sessionId } = (await this.send("Target.attachToTarget", { targetId, flatten: true })) as { sessionId: string };
		try {
			await this.send("Page.enable", {}, sessionId);
			await this.send("Page.addScriptToEvaluateOnNewDocument", { source: options.script }, sessionId);
			await this.send("Emulation.setCPUThrottlingRate", { rate: options.throttle }, sessionId);
			if (options.network) {
				await this.send("Network.enable", {}, sessionId);
				await this.send("Network.emulateNetworkConditions", { offline: false, ...options.network }, sessionId);
			}
			const loaded = new Promise<void>((done) => this.#listeners.set(`${sessionId}:Page.loadEventFired`, done));
			await this.send("Page.navigate", { url }, sessionId);
			await loaded;
			return await block(async <R>(expression: string) => {
				const reply = (await this.send("Runtime.evaluate", { expression, awaitPromise: true, returnByValue: true }, sessionId)) as {
					result: { value: R };
					exceptionDetails?: { exception?: { description?: string } };
				};
				if (reply.exceptionDetails) throw new Error(reply.exceptionDetails.exception?.description ?? expression);
				return reply.result.value;
			});
		} finally {
			await this.send("Target.disposeBrowserContext", { browserContextId });
		}
	}

	async version(): Promise<string> {
		return (await this.send("Browser.getVersion")).product as string;
	}

	close() {
		this.socket.close();
		this.process.kill();
	}
}

/** What a result was measured on, and the commit it measured, which a later run that reuses it names. */
export const machine = () => ({
	cpu: cpus()[0]?.model.trim() ?? "unknown",
	threads: cpus().length,
	memory: `${Math.round(totalmem() / 2 ** 30)} GB`,
	date: new Date().toISOString().slice(0, 10),
	commit: execFileSync("git", ["rev-parse", "--short", "HEAD"], { cwd: import.meta.dirname, encoding: "utf8" }).trim(),
});
