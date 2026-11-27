/**
 * Cold loads of builds of the `todo` page: `bun load.ts <runs> <label=folder>...`, each folder holding `index.html`, `app.mjs` and maybe `app.css`.
 * Every load uses a fresh browser context, the builds take turns in a rotating order so a drift of the machine hits them alike, and each build first
 * passes the same behavior checks. With `NET=slow4g`, Chrome's slow 4G preset applies. Results go to `results/load-<network>.json`.
 */
import { existsSync, readFileSync } from "node:fs";
import { extname, join } from "node:path";
import { brotliCompressSync, constants, gzipSync } from "node:zlib";
import { Chrome, machine, type Network } from "./chrome.ts";
import { save, summary } from "./stats.ts";

const [runsArgument, ...targets] = process.argv.slice(2);
const runs = Number(runsArgument);
if (!Number.isInteger(runs) || runs < 1 || targets.length === 0) throw new Error("usage: bun load.ts <runs> <label=folder>...");

/** 150 ms round trip, 1.6 Mbit/s down. */
const network: Network | undefined =
	process.env.NET === "slow4g" ? { latency: 150, downloadThroughput: 200_000, uploadThroughput: 93_750 } : undefined;
const TYPES: Record<string, string> = { ".html": "text/html; charset=utf-8", ".mjs": "text/javascript; charset=utf-8", ".css": "text/css" };
const brotli = (data: Uint8Array) => brotliCompressSync(data, { params: { [constants.BROTLI_PARAM_QUALITY]: 11 } });

/**
 * The client marks its own start and end, the latter after the microtasks it queued. Timing it from outside would also count the wait for the
 * stylesheet and for the first frame, which on localhost is several times the script itself.
 */
const marked = (client: string) => `performance.mark("start");${client}\n;queueMicrotask(() => performance.mark("end"));`;

/** Serves a folder like a static host: Brotli at quality 11, nothing cached. The client gets the marks of [marked]. */
function serve(folder: string) {
	const compressed = new Map<string, Uint8Array<ArrayBuffer>>();
	return Bun.serve({
		hostname: "127.0.0.1",
		port: 0,
		fetch(request) {
			const { pathname } = new URL(request.url);
			const path = join(folder, pathname === "/" ? "index.html" : pathname);
			if (!existsSync(path)) return new Response(null, { status: 404 });
			let body = compressed.get(path);
			if (!body) {
				const content = path.endsWith(".mjs") ? Buffer.from(marked(readFileSync(path, "utf8"))) : readFileSync(path);
				compressed.set(path, (body = new Uint8Array(brotli(content))));
			}
			return new Response(body, {
				headers: { "content-type": TYPES[extname(path)] ?? "application/octet-stream", "cache-control": "no-store", "content-encoding": "br" },
			});
		},
	});
}

const ERRORS = `
window.__errors = [];
addEventListener('error', e => __errors.push(String(e.error?.stack ?? e.message)));
addEventListener('unhandledrejection', e => __errors.push(String(e.reason)));
`;

/** The interactions of the end to end test of `todo`, each followed by a wait for the DOM. Gives the expectations that fail. */
const BEHAVIOR = `(async () => {
	const settle = () => new Promise(d => requestAnimationFrame(() => requestAnimationFrame(() => setTimeout(d, 0))));
	const $ = s => document.querySelector(s);
	const failures = [];
	const check = (name, actual, expected) => { if (actual !== expected) failures.push(name + ': expected ' + JSON.stringify(expected) + ', got ' + JSON.stringify(actual)) };
	const items = () => [...document.querySelectorAll('#todos li span')].map(i => i.textContent).join('|');
	const click = async s => { const element = $(s); if (!element) return failures.push('missing ' + s); element.click(); await settle() };
	await settle();
	check('mounted', document.documentElement.dataset.mounted, 'input');
	check('title', document.title, '2 todos');
	$('#draft').value = 'Ship it'; $('#draft').dispatchEvent(new Event('input', { bubbles: true })); await settle();
	check('add enabled', $('#add').disabled, false);
	await click('#add');
	check('items', items(), 'Write the compiler|Test it end to end|Ship it');
	check('draft cleared', $('#draft').value, '');
	check('title 3', document.title, '3 todos');
	check('previous count', document.documentElement.dataset.previousCount, '2');
	await click('#todos li:nth-child(3) input');
	check('open', $('#open').textContent, '1');
	await click('#show-done');
	check('filtered', items(), 'Test it end to end');
	check('summary', $('#summary')?.textContent, 'Only one task shown.');
	await click('#show-done');
	const first = $('#todos li');
	await click('#reverse');
	check('reversed', items(), 'Ship it|Test it end to end|Write the compiler');
	check('keyed node reused', document.querySelectorAll('#todos li')[2] === first, true);
	await click('#reverse');
	await click('#todos li:nth-child(1) button');
	check('removed', items(), 'Test it end to end|Ship it');
	check('percent', $('#percent').textContent, '50% done');
	check('bar', $('.bar').getAttribute('style').includes('50%'), true);
	await click('.stepper .more');
	check('stepper', $('#step').textContent, 'Step is 3');
	check('stepper clicks', $('.stepper').dataset.clicks, '1');
	await click('#ticker');
	await new Promise(d => setTimeout(d, 120));
	check('ticks', Number($('#ticks')?.textContent.split(' ')[0]) > 1, true);
	await click('#ticker');
	check('ticker gone', $('#ticks'), null);
	check('ticker cleanup', document.documentElement.dataset.ticker, 'stopped');
	await click('#complete');
	check('completed', $('#open').textContent, '0');
	check('footer', $('footer').getAttribute('data-count'), '2');
	return failures.concat(__errors);
})()`;

/**
 * `script` is the time the client runs, which hydrates the page. `ready` is `DOMContentLoaded` from the start of the navigation, which comes once the
 * client ran.
 */
const TIMES = `(() => {
	const [navigation] = performance.getEntriesByType('navigation');
	const [start] = performance.getEntriesByName('start');
	const [end] = performance.getEntriesByName('end');
	return { script: end.startTime - start.startTime, ready: navigation.domContentLoadedEventStart };
})()`;

/** From a click that reverses the list to the change of its DOM. */
const CLICK = `new Promise(done => {
	let start = 0;
	new MutationObserver((_, observer) => { observer.disconnect(); done(performance.now() - start) }).observe(document.querySelector('#todos'), { childList: true, subtree: true });
	setTimeout(() => { start = performance.now(); document.querySelector('#reverse').click() }, 0);
})`;

const chrome = await Chrome.launch();
const sites = targets.map((target) => {
	const [label, folder] = target.split("=") as [string, string];
	const js = readFileSync(join(folder, "app.mjs"));
	const size = (name: string) => (existsSync(join(folder, name)) ? brotli(readFileSync(join(folder, name))).length : 0);
	return {
		label,
		server: serve(folder),
		sizes: { raw: js.length, gzip: gzipSync(js, { level: 9 }).length, brotli: brotli(js).length, css: size("app.css"), html: size("index.html") },
	};
});

for (const { label, server } of sites) {
	const failures = await chrome.page(server.url.href, { throttle: 1, script: ERRORS }, (evaluate) => evaluate<string[]>(BEHAVIOR));
	if (failures.length > 0) throw new Error(`${label} doesn't behave like the others:\n${failures.join("\n")}`);
}

const rows: object[] = [];
for (const throttle of [1, 4]) {
	const samples = sites.map(() => ({ script: [] as number[], ready: [] as number[], click: [] as number[] }));
	/** Run 0 warms the browser process up. */
	for (let run = 0; run <= runs; run++) {
		for (let turn = 0; turn < sites.length; turn++) {
			const index = (run + turn) % sites.length;
			const times = await chrome.page(sites[index]!.server.url.href, { throttle, network, script: ERRORS }, async (evaluate) => ({
				...(await evaluate<{ script: number; ready: number }>(TIMES)),
				click: await evaluate<number>(CLICK),
			}));
			if (run === 0) continue;
			samples[index]!.script.push(times.script);
			samples[index]!.ready.push(times.ready);
			samples[index]!.click.push(times.click);
		}
	}
	for (const [index, { label }] of sites.entries()) {
		const { script, ready, click } = samples[index]!;
		const row = { build: label, throttle, script: summary(script), ready: summary(ready), click: summary(click) };
		console.log(`${label} ${throttle}x: script ${row.script.median} ms, ready ${row.ready.median} ms, click ${row.click.median} ms`);
		rows.push(row);
	}
}

const name = network ? "slow4g" : "localhost";
await save(`load-${name}`, {
	...machine(),
	browser: await chrome.version(),
	network: name,
	builds: sites.map(({ label, sizes }) => ({ build: label, ...sizes })),
	rows,
});
for (const { server } of sites) server.stop(true);
chrome.close();
