package io.github.ayfri.lithe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import web.dom.Element
import kotlin.coroutines.CoroutineContext

private external fun queueMicrotask(callback: () -> Unit)

private external fun requestAnimationFrame(callback: (time: Double) -> Unit): Int

private external fun cancelAnimationFrame(id: Int)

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
fun hydrate(root: Element, content: @Composable () -> Unit): Hydration {
	val context = Scheduler.context
	val recomposer = Recomposer(context)
	CoroutineScope(context).launch(start = CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
	val applier = DomApplier(root)
	val composition = Composition(applier, recomposer)
	composition.setContent(content)
	/** The applier already finished after applying the changes, a content that composes nothing applies none. */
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
		val id = requestAnimationFrame { continuation.resumeWith(runCatching { onFrame((it * 1_000_000).toLong()) }) }
		continuation.invokeOnCancellation { cancelAnimationFrame(id) }
	}
}
