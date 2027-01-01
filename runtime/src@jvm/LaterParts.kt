package io.github.ayfri.lithe

import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** How long a page waits for its values in all before it leaves without them: a quick one comes with the page, where a `@pending` would only flash. */
private val PATIENCE = 50.milliseconds

/**
 * Puts the `<template>` before it where the `@pending` it replaces is, and leaves the comments a page that waited has. It finds the template on its own, so
 * every part has the same script, which one hash allows in a content security policy.
 */
private const val PLACE =
	"(s=>{let t=s.previousSibling,i=t.getAttribute(\"lithe-for\"),n=document.evaluate(`//comment()[.=\"[\${i}\"]`,document).iterateNext(),e;" +
		"while((e=n.nextSibling).data!=\"]\"+i)e.remove();n.data=\"[\";e.data=\"]\";n.after(t.content);t.remove();s.remove()})(document.currentScript)"

/**
 * The contents of `@await` a page is sent without, each with its `@pending` in the page until its value is there. Their [parts] come in the order the values
 * do, and [onFailure] is told what fails in one, which then shows nothing.
 */
internal class LaterParts(private val onFailure: (Throwable) -> Unit) {
	private val start = TimeSource.Monotonic.markNow()
	private val ready = LinkedBlockingQueue<() -> String>()
	private var count = 0
	private var waiting = 0

	/** Whether the page is sent, its `<head>` with it. */
	var sent = false
		private set

	val isEmpty get() = waiting == 0

	/** Waits for [loaded], for the time the page has left. */
	fun isInTime(loaded: CompletableFuture<*>): Boolean = try {
		loaded.get((PATIENCE - start.elapsedNow()).inWholeNanoseconds.coerceAtLeast(0), TimeUnit.NANOSECONDS)
		true
	} catch (_: TimeoutException) {
		false
	}

	/** Leaves [content] for when [loaded] is there, and gives the number that names its place. */
	fun add(loaded: CompletableFuture<*>, content: () -> String): Int {
		val number = ++count
		waiting++
		loaded.thenRun {
			ready.add {
				val html = try {
					content()
				} catch (error: Throwable) {
					onFailure(error)
					""
				}
				"<template lithe-for=\"$number\">$html</template><script>$PLACE</script>"
			}
		}
		return number
	}

	fun fail(error: Throwable) = onFailure(error)

	/** Blocks until the next one is there. A part may leave others for later, which come after it. */
	val parts: Sequence<String> = generateSequence {
		sent = true
		if (waiting == 0) null else {
			waiting--
			detached { ready.take()() }
		}
	}
}
