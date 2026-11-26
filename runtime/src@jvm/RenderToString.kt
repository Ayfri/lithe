package io.github.ayfri.lithe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext

/**
 * Renders [content] to the HTML string the browser parses back into the DOM that `hydrate` adopts.
 *
 * The output has no whitespace, listeners or hydration markers. `SideEffect` and `DisposableEffect` run on the server, `LaunchedEffect` does not.
 */
fun renderToString(content: @Composable () -> Unit): String {
	val root = HtmlElement("")
	val recomposer = Recomposer(NoDispatch)
	val composition = Composition(HtmlApplier(root), recomposer)
	try {
		composition.setContent(content)
		return buildString { for (child in root.children) child.writeTo(this) }
	} finally {
		/** `dispose` clears the applier, so the tree is serialized first. */
		composition.dispose()
		recomposer.cancel()
	}
}

/** Coroutines launched by effects never start on the server, `LaunchedEffect` is browser work. */
private object NoDispatch : CoroutineDispatcher() {
	override fun dispatch(context: CoroutineContext, block: Runnable) {}
}
