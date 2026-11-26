package io.github.ayfri.lithe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.browser.window
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.CoroutineContext
import org.w3c.dom.Element as DomElement

private external fun queueMicrotask(callback: () -> Unit)

/** A hydrated composition. */
class Hydration internal constructor(private val composition: Composition, private val recomposer: Recomposer) {
	/** Removes the composed nodes and stops recomposition and effects. */
	fun dispose() {
		composition.dispose()
		recomposer.cancel()
	}
}

/**
 * Hydrates the server-rendered children of [root], an empty root is rendered from scratch.
 *
 * State writes are applied in a microtask, so all writes of one handler become one notification. Recomposition runs on `requestAnimationFrame`,
 * which merges several input events into one frame and sleeps in hidden tabs.
 */
fun hydrate(root: DomElement, content: @Composable () -> Unit): Hydration {
	val context = Scheduler.context
	val recomposer = Recomposer(context)
	CoroutineScope(context).launch(start = CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
	val applier = DomApplier(root)
	val composition = Composition(applier, recomposer)
	composition.setContent(content)
	applier.finishHydration()
	return Hydration(composition, recomposer)
}

/** Shared by every root: the first use registers the one write observer that schedules `Snapshot.sendApplyNotifications()`. */
private object Scheduler {
	val context = MicrotaskDispatcher + AnimationFrameClock
	private var applyScheduled = false

	init {
		Snapshot.registerGlobalWriteObserver {
			if (!applyScheduled) {
				applyScheduled = true
				queueMicrotask {
					applyScheduled = false
					Snapshot.sendApplyNotifications()
				}
			}
		}
	}
}

private object MicrotaskDispatcher : CoroutineDispatcher() {
	override fun dispatch(context: CoroutineContext, block: Runnable) = queueMicrotask { block.run() }
}

private object AnimationFrameClock : MonotonicFrameClock {
	override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = suspendCancellableCoroutine { continuation ->
		val id = window.requestAnimationFrame { continuation.resumeWith(runCatching { onFrame((it * 1_000_000).toLong()) }) }
		continuation.invokeOnCancellation { window.cancelAnimationFrame(id) }
	}
}
