/**
 * The reactivity graphs of `benchmarks/table` (`src@js/bench/graphs.kt`) with Solid: a signal, a memo and an effect where Lithe has a state, a `derived`
 * and an `effect`. The page applies the writes of a step in a microtask, like Lithe.
 */
import { createEffect, createMemo, createRoot, createSignal, type Accessor, type Setter } from "solid-js";

/** One graph: each [step] writes sources, which the page applies in a microtask, and [check] tells whether the values match the last step. */
export type Graph = { iterations: number; step: (step: number) => void; check: () => boolean };

/** What keeps the computations from being optimized away. */
let sink = 0;

const busy = () => {
	let a = 0;
	for (let i = 0; i < 100; i++) a++;
	sink += a;
};

const effect = <T,>(read: Accessor<T>, use: (value: T) => void) => createEffect(read, (value) => void use(value));
const source = (value: number): [Accessor<number>, Setter<number>] => createSignal(value);

const deep = (): Graph => {
	const length = 50;
	const [head, setHead] = source(0);
	let last = createMemo(() => head());
	for (let i = 1; i < length; i++) {
		const previous = last;
		last = createMemo(() => previous() + 1);
	}
	const tail = last;
	effect(tail, (value) => (sink += value));
	return { iterations: 500, step: (step) => setHead(step + 1), check: () => tail() === head() + length - 1 };
};

const broad = (): Graph => {
	const [head, setHead] = source(0);
	let last = createMemo(() => head());
	for (let i = 0; i < 50; i++) {
		const current = createMemo(() => head() + i);
		const next = createMemo(() => current() + 1);
		effect(next, (value) => (sink += value));
		last = next;
	}
	const tail = last;
	return { iterations: 100, step: (step) => setHead(step + 1), check: () => tail() === head() + 50 };
};

const diamond = (): Graph => {
	const width = 5;
	const [head, setHead] = source(0);
	const branches = Array.from({ length: width }, () => createMemo(() => head() + 1));
	const sum = createMemo(() => branches.reduce((total, branch) => total + branch(), 0));
	effect(sum, (value) => (sink += value));
	return { iterations: 500, step: (step) => setHead(step + 1), check: () => sum() === (head() + 1) * width };
};

const triangle = (): Graph => {
	const width = 10;
	const [head, setHead] = source(0);
	let current = createMemo(() => head());
	const list: Accessor<number>[] = [];
	for (let i = 0; i < width; i++) {
		const previous = current;
		list.push(previous);
		current = createMemo(() => previous() + 1);
	}
	const sum = createMemo(() => list.reduce((total, read) => total + read(), 0));
	effect(sum, (value) => (sink += value));
	return { iterations: 200, step: (step) => setHead(step + 1), check: () => sum() === width * head() + (width * (width - 1)) / 2 };
};

const mux = (): Graph => {
	const heads = Array.from({ length: 100 }, () => source(0));
	const joined = createMemo(() => heads.map(([head]) => head()));
	const split = heads.map((_, index) => createMemo(() => joined()[index]!)).map((from) => createMemo(() => from() + 1));
	for (const value of split) effect(value, (current) => (sink += current));
	return {
		iterations: heads.length,
		step: (step) => heads[step]![1]((value) => value + 1),
		check: () => split.every((value, index) => value() === heads[index]![0]() + 1),
	};
};

const repeated = (): Graph => {
	const size = 30;
	const [head, setHead] = source(0);
	const current = createMemo(() => {
		let result = 0;
		for (let i = 0; i < size; i++) result += head();
		return result;
	});
	effect(current, (value) => (sink += value));
	return { iterations: 500, step: (step) => setHead(step + 1), check: () => current() === head() * size };
};

const unstable = (): Graph => {
	const [head, setHead] = source(0);
	const double = createMemo(() => head() * 2);
	const inverse = createMemo(() => -head());
	const current = createMemo(() => {
		let result = 0;
		for (let i = 0; i < 20; i++) result += head() % 2 !== 0 ? double() : inverse();
		return result;
	});
	effect(current, (value) => (sink += value));
	return { iterations: 500, step: (step) => setHead(step + 1), check: () => current() === 20 * (head() % 2 !== 0 ? head() * 2 : -head()) };
};

const avoidable = (): Graph => {
	const [head, setHead] = source(0);
	const first = createMemo(() => head());
	const second = createMemo(() => {
		first();
		return 0;
	});
	const third = createMemo(() => {
		busy();
		return second() + 1;
	});
	const fourth = createMemo(() => third() + 2);
	const fifth = createMemo(() => fourth() + 3);
	effect(fifth, (value) => {
		sink += value;
		busy();
	});
	return { iterations: 1000, step: (step) => setHead(step + 1), check: () => fifth() === 6 };
};

/** Many effects on one source, of which each run reads it again: what a selection shared by the rows of a list does. */
const fanout = (): Graph => {
	const [head, setHead] = source(0);
	let runs = 0;
	for (let index = 0; index < 5000; index++)
		effect(head, (value) => {
			if (value === index) runs++;
		});
	return { iterations: 10, step: (step) => setHead(step + 1), check: () => runs > 0 };
};

/** One computation over many sources, of which one changes at a time. */
const wide = (): Graph => {
	const sources = Array.from({ length: 2000 }, (_, index) => source(index));
	const sum = createMemo(() => sources.reduce((total, [read]) => total + read(), 0));
	effect(sum, (value) => (sink += value));
	return {
		iterations: 20,
		step: (step) => sources[step]![1]((value) => value - 1),
		check: () => sum() === sources.reduce((total, [read]) => total + read(), 0),
	};
};

const graphs: Record<string, () => Graph> = { deep, broad, diamond, triangle, mux, repeated, unstable, avoidable, fanout, wide };

/** Builds the graph [name] and gives it to the test page as `graph`. */
export function exposeGraph(name: string) {
	if (name in graphs) (globalThis as { graph?: Graph }).graph = createRoot(() => graphs[name]!());
}
