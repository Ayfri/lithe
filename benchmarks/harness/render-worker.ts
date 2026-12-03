/** A worker of `render.ts`: runs `loops` requests at a time on `url` until `until`, and gives the time of each, body read included. */
self.onmessage = async ({ data }: MessageEvent<{ url: string; until: number; loops: number }>) => {
	const times: number[] = [];
	const loop = async () => {
		while (Date.now() < data.until) {
			const start = performance.now();
			const response = await fetch(data.url);
			await response.arrayBuffer();
			if (!response.ok) throw new Error(`${data.url} answered ${response.status}`);
			times.push(performance.now() - start);
		}
	};
	await Promise.all(Array.from({ length: data.loops }, loop));
	self.postMessage(times);
};
