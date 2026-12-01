/**
 * The reactivity graphs of `benchmarks/table` (`src@js/bench/graphs.kt`) with Svelte: `$state` where Lithe has a state, `$derived` where it has a
 * `derived` and `$effect` where it has an `effect`. The page applies the writes of a step in a microtask, like Lithe.
 */

class Source {
	constructor(initial) {
		this.value = $state(initial)
	}
}

class Memo {
	constructor(read) {
		this.value = $derived(read())
	}
}

/** What keeps the computations from being optimized away. */
let sink = 0

const busy = () => {
	let a = 0
	for (let i = 0; i < 100; i++) a++
	sink += a
}

const deep = () => {
	const length = 50
	const head = new Source(0)
	let last = new Memo(() => head.value)
	for (let i = 1; i < length; i++) {
		const previous = last
		last = new Memo(() => previous.value + 1)
	}
	const tail = last
	$effect(() => {
		sink += tail.value
	})
	return { iterations: 500, step: step => (head.value = step + 1), check: () => tail.value === head.value + length - 1 }
}

const broad = () => {
	const head = new Source(0)
	let last = new Memo(() => head.value)
	for (let i = 0; i < 50; i++) {
		const current = new Memo(() => head.value + i)
		const next = new Memo(() => current.value + 1)
		$effect(() => {
			sink += next.value
		})
		last = next
	}
	const tail = last
	return { iterations: 100, step: step => (head.value = step + 1), check: () => tail.value === head.value + 50 }
}

const diamond = () => {
	const width = 5
	const head = new Source(0)
	const branches = Array.from({ length: width }, () => new Memo(() => head.value + 1))
	const sum = new Memo(() => branches.reduce((total, branch) => total + branch.value, 0))
	$effect(() => {
		sink += sum.value
	})
	return { iterations: 500, step: step => (head.value = step + 1), check: () => sum.value === (head.value + 1) * width }
}

const triangle = () => {
	const width = 10
	const head = new Source(0)
	let current = new Memo(() => head.value)
	const list = []
	for (let i = 0; i < width; i++) {
		const previous = current
		list.push(previous)
		current = new Memo(() => previous.value + 1)
	}
	const sum = new Memo(() => list.reduce((total, memo) => total + memo.value, 0))
	$effect(() => {
		sink += sum.value
	})
	return { iterations: 200, step: step => (head.value = step + 1), check: () => sum.value === width * head.value + (width * (width - 1)) / 2 }
}

const mux = () => {
	const heads = Array.from({ length: 100 }, () => new Source(0))
	const joined = new Memo(() => heads.map(head => head.value))
	const split = heads.map((_, index) => new Memo(() => joined.value[index])).map(from => new Memo(() => from.value + 1))
	for (const value of split)
		$effect(() => {
			sink += value.value
		})
	return {
		iterations: heads.length,
		step: step => heads[step].value++,
		check: () => split.every((value, index) => value.value === heads[index].value + 1),
	}
}

const repeated = () => {
	const size = 30
	const head = new Source(0)
	const current = new Memo(() => {
		let result = 0
		for (let i = 0; i < size; i++) result += head.value
		return result
	})
	$effect(() => {
		sink += current.value
	})
	return { iterations: 500, step: step => (head.value = step + 1), check: () => current.value === head.value * size }
}

const unstable = () => {
	const head = new Source(0)
	const double = new Memo(() => head.value * 2)
	const inverse = new Memo(() => -head.value)
	const current = new Memo(() => {
		let result = 0
		for (let i = 0; i < 20; i++) result += head.value % 2 !== 0 ? double.value : inverse.value
		return result
	})
	$effect(() => {
		sink += current.value
	})
	return {
		iterations: 500,
		step: step => (head.value = step + 1),
		check: () => current.value === 20 * (head.value % 2 !== 0 ? head.value * 2 : -head.value),
	}
}

const avoidable = () => {
	const head = new Source(0)
	const first = new Memo(() => head.value)
	const second = new Memo(() => {
		first.value
		return 0
	})
	const third = new Memo(() => {
		busy()
		return second.value + 1
	})
	const fourth = new Memo(() => third.value + 2)
	const fifth = new Memo(() => fourth.value + 3)
	$effect(() => {
		sink += fifth.value
		busy()
	})
	return { iterations: 1000, step: step => (head.value = step + 1), check: () => fifth.value === 6 }
}

/** Many effects on one source, of which each run reads it again: what a selection shared by the rows of a list does. */
const fanout = () => {
	const head = new Source(0)
	let runs = 0
	for (let index = 0; index < 5000; index++)
		$effect(() => {
			if (head.value === index) runs++
		})
	return { iterations: 10, step: step => (head.value = step + 1), check: () => runs > 0 }
}

/** One computation over many sources, of which one changes at a time. */
const wide = () => {
	const sources = Array.from({ length: 2000 }, (_, index) => new Source(index))
	const sum = new Memo(() => sources.reduce((total, source) => total + source.value, 0))
	$effect(() => {
		sink += sum.value
	})
	return {
		iterations: 20,
		step: step => sources[step].value--,
		check: () => sum.value === sources.reduce((total, source) => total + source.value, 0),
	}
}

const graphs = { deep, broad, diamond, triangle, mux, repeated, unstable, avoidable, fanout, wide }

/** Builds the graph `name` and gives it to the test page as `graph`. */
export const exposeGraph = name => {
	if (name in graphs) {
		$effect.root(() => {
			globalThis.graph = graphs[name]()
		})
	}
}
