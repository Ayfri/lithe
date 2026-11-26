package io.github.ayfri.lithe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

/** Runs [block] once the component is in the page, a lambda it returns runs when the component leaves. */
@Composable
fun mount(block: () -> Any?) {
	DisposableEffect(Unit) {
		val result = block()
		onDispose { runCleanup(result) }
	}
}

/** Runs [block] after the first render and again whenever one of the [keys] changes, a lambda it returns runs before the next run or on leave. */
@Composable
fun effect(vararg keys: Any?, block: () -> Any?) {
	DisposableEffect(*keys) {
		val result = block()
		onDispose { runCleanup(result) }
	}
}
