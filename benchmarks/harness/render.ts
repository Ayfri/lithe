/**
 * Renders the table page of 1,000 rows on each request: Lithe in Ktor (`benchmarks/ktor-render`, the `respondLithe` of a server), against the server
 * builds of Svelte and Solid in `Bun.serve` (`render-server.ts`), and writes `results/render.json`: `bun render.ts <rounds>`, after `bun run svelte`,
 * `bun run solid` and `./kotlin publish mavenLocal`, with `JAVA_HOME` on a JDK 17 or newer.
 *
 * The servers run at the same time in their own processes and take turns: each turn warms its server up for [WARMUP] ms, which the JIT of the JVM
 * needs, then measures it for [DURATION] ms, under each of the [LOADS]. With one request in flight, the latency is the cost of a render and its HTTP
 * round trip. With 16, the JVM renders on several threads where `Bun.serve` has one, so the throughput compares the servers as they run, not the cost of a
 * render. The workers of the load share the 12 threads of the machine with the servers.
 */
import { join } from "node:path";
import { machine } from "./chrome.ts";
import { REPOSITORY } from "./repository.ts";
import { save } from "./stats.ts";

const rounds = Number(process.argv[2] ?? 3);
const WARMUP = 10_000;
const DURATION = 10_000;
/** Workers, and the requests each keeps in flight. */
const LOADS = [{ workers: 1, loops: 1 }, { workers: 4, loops: 4 }] as const;

type Server = { name: string; port: number; process: Bun.Subprocess };

async function start(name: string, port: number, command: string[], cwd: string): Promise<Server> {
	const process = Bun.spawn(command, { cwd, stdout: "ignore", stderr: "inherit" });
	const until = Date.now() + 300_000;
	while (Date.now() < until) {
		if (await fetch(`http://127.0.0.1:${port}/`).then((response) => response.ok, () => false)) return { name, port, process };
		await Bun.sleep(500);
	}
	throw new Error(`${name} didn't answer on ${port}`);
}

/** The time of each request [server] answers in [duration] ms under [load]. */
async function measure(server: Server, duration: number, load: (typeof LOADS)[number]) {
	const until = Date.now() + duration;
	const workers = Array.from({ length: load.workers }, () => new Worker(new URL("render-worker.ts", import.meta.url)));
	const times = await Promise.all(
		workers.map(
			(worker) =>
				new Promise<number[]>((resolve) => {
					worker.onmessage = ({ data }: MessageEvent<number[]>) => resolve(data);
					worker.postMessage({ url: `http://127.0.0.1:${server.port}/`, until, loops: load.loops });
				}),
		),
	);
	for (const worker of workers) worker.terminate();
	return times.flat().toSorted((a, b) => a - b);
}

const percentile = (sorted: number[], rank: number) => Math.round(sorted[Math.min(sorted.length - 1, Math.floor(sorted.length * rank))]! * 100) / 100;

const project = join(REPOSITORY, "benchmarks", "ktor-render");
/** Gradle writes the class path and the harness starts the JVM itself, which stopping a Gradle `run` on Windows would leave running. */
const gradle = Bun.spawn([join(project, process.platform === "win32" ? "gradlew.bat" : "gradlew"), "serverArgs", "--console=plain", "-q"], {
	cwd: project,
	stdout: "inherit",
	stderr: "inherit",
});
if ((await gradle.exited) !== 0) throw new Error("the Gradle build of benchmarks/ktor-render failed");
const java = process.env.JAVA_HOME ? join(process.env.JAVA_HOME, "bin", "java") : "java";
const servers = [
	await start("lithe", 8091, [java, `@${join(project, "build", "server.args")}`, "ServerKt", "8091"], project),
	await start("svelte", 8092, ["bun", "render-server.ts", "svelte", "8092"], import.meta.dirname),
	await start("solid", 8093, ["bun", "render-server.ts", "solid", "8093"], import.meta.dirname),
];

try {
	const sizes: Record<string, number> = {};
	for (const server of servers) {
		const html = await (await fetch(`http://127.0.0.1:${server.port}/`)).text();
		const rows = html.match(/<tr[ >]/g)?.length ?? 0;
		if (rows !== 1000) throw new Error(`${server.name} renders ${rows} rows`);
		sizes[server.name] = html.length;
	}
	console.log("characters per page", sizes);
	const loads = LOADS.map((load) => {
		const results = Object.fromEntries(servers.map((server) => [server.name, { rps: [] as number[], p50: [] as number[], p99: [] as number[] }]));
		return { inFlight: load.workers * load.loops, load, results };
	});
	for (let round = 0; round < rounds; round++) {
		for (let turn = 0; turn < servers.length; turn++) {
			const server = servers[(round + turn) % servers.length]!;
			for (const { inFlight, load, results } of loads) {
				await measure(server, WARMUP, load);
				const times = await measure(server, DURATION, load);
				const result = results[server.name]!;
				result.rps.push(Math.round(times.length / (DURATION / 1000)));
				result.p50.push(percentile(times, 0.5));
				result.p99.push(percentile(times, 0.99));
				console.log(`round ${round + 1}, ${server.name}, ${inFlight} in flight: ${result.rps.at(-1)} requests/s, p50 ${result.p50.at(-1)} ms, p99 ${result.p99.at(-1)} ms`);
			}
		}
	}
	await save("render", {
		...machine(),
		rounds,
		warmup: WARMUP,
		duration: DURATION,
		characters: sizes,
		loads: loads.map(({ inFlight, results }) => ({ inFlight, servers: results })),
	});
} finally {
	for (const server of servers) server.process.kill();
}
