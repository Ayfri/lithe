package io.github.ayfri.lithe

/** Runs [block] once the component is in the page, a lambda it returns runs when the component leaves. */
fun mount(block: () -> Any?) = afterRender(block)

/**
 * Runs [block] after the first render and again whenever the [keys] change, a lambda it returns runs before the next run or on leave. A component writes
 * `effect(a, b) { }`, which the compiler turns into `effect({ listOf<Any?>(a, b) }) { }`.
 */
fun effect(keys: () -> List<Any?>, block: () -> Any?) {
	val current = Derived(keys)
	Effect {
		current.value
		afterRender(block)
	}
}
