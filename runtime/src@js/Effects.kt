package io.github.ayfri.lithe

/** Runs [block] once the component is in the page, [onDispose] registers what runs when it leaves. */
fun mount(block: () -> Unit) = afterRender(block)

/**
 * Runs [block] after the first render, and again after the page updates each time a value it read changes. A value read in a callback that runs later
 * isn't followed, and [untracked] reads one without following it.
 */
fun effect(block: () -> Unit) {
	Effect(deferred = true, block)
}
