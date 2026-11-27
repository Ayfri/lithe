/** The summary of the samples of one measurement. */
export type Summary = { median: number; min: number; max: number; samples: number };

export function summary(values: number[]): Summary {
	if (values.length === 0) throw new Error("no sample");
	const sorted = values.toSorted((a, b) => a - b);
	const middle = (sorted[(sorted.length - 1) >> 1]! + sorted[sorted.length >> 1]!) / 2;
	const round = (value: number) => Math.round(value * 10) / 10;
	return { median: round(middle), min: round(sorted[0]!), max: round(sorted.at(-1)!), samples: sorted.length };
}

/** Writes [data] as `results/<name>.json`, which the charts read. */
export async function save(name: string, data: unknown) {
	await Bun.write(`${import.meta.dirname}/results/${name}.json`, `${JSON.stringify(data, null, "\t")}\n`);
}
