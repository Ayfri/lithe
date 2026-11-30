/** The rows of the table pages of the other libraries, which render the ones of `benchmarks/table`. */
export type Row = { id: number; label: string };

const ADJECTIVES = "pretty large big small tall short long handsome plain quaint clean elegant easy angry crazy helpful mushy odd unsightly".split(" ");
const COLOURS = "red yellow blue green pink brown purple brown white black orange".split(" ");
const NOUNS = "table chair house bbq desk car pony cookie sandwich burger pizza mouse keyboard".split(" ");

let nextId = 1;
/** The seed of the rows of `benchmarks/table`, so every page renders the same ones. */
let seed = 20261126;

const random = (bound: number) => {
	seed = (seed * 48271) % 2147483647;
	return seed % bound;
};

export const buildRows = (count: number): Row[] =>
	Array.from({ length: count }, () => ({
		id: nextId++,
		label: `${ADJECTIVES[random(ADJECTIVES.length)]} ${COLOURS[random(COLOURS.length)]} ${NOUNS[random(NOUNS.length)]}`,
	}));

export const swapped = <T,>(rows: readonly T[], first: number, second: number): readonly T[] => {
	if (rows.length <= second) return rows;
	const copy = rows.slice();
	copy[first] = rows[second]!;
	copy[second] = rows[first]!;
	return copy;
};
