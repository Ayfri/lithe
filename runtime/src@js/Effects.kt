package io.github.ayfri.lithe

/**
 * Runs [block] once, in the browser, after the component is hydrated or created. It doesn't run during static rendering, so code that needs the DOM or
 * browser APIs goes here. [onDispose] inside it registers what runs when the component leaves the page.
 *
 * ```kotlin
 * mount {
 * 	val observer = ResizeObserver { entries, _ -> width = entries[0].contentRect.width.toInt() }
 * 	observer.observe(document.body)
 * 	onDispose { observer.disconnect() }
 * }
 * ```
 *
 * See [Effects](https://lithe.ayfri.com/docs/components/state#effects).
 */
fun mount(block: () -> Unit) = afterRender(block)

/**
 * Runs [block] in the browser after the first render, and again after the page updates each time a state, derived value or prop it read changes. It doesn't
 * run during static rendering. A value read in a callback that runs later, like a timer's, isn't followed, and [untracked] reads one without following it.
 * Each run first runs the [onDispose] cleanups of the previous one, and the last run's go when the component leaves the page.
 *
 * ```kotlin
 * var running by state(false)
 * var seconds by state(0)
 *
 * effect {
 * 	if (!running) return@effect // the effect runs again when `running` changes
 * 	val timer = setInterval({ seconds++ }, 1000) // `seconds` is read in a callback, which isn't followed
 * 	onDispose { clearInterval(timer) }
 * }
 * ```
 *
 * See [Effects](https://lithe.ayfri.com/docs/components/state#effects) and [When things run](https://lithe.ayfri.com/docs/components/state#when-things-run).
 */
fun effect(block: () -> Unit) {
	Effect(deferred = true, block)
}
