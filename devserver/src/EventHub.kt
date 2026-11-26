package io.github.ayfri.lithe.devserver

import com.sun.net.httpserver.HttpExchange
import java.io.IOException
import java.util.concurrent.BlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit.SECONDS

/** Fans server-sent events out to the open browser tabs, one queue per tab. [boot] changes on every server start, so a tab can tell a restart. */
class EventHub(private val boot: String) {
	private val clients = ConcurrentHashMap.newKeySet<BlockingQueue<SseEvent>>()
	private var changes = 0

	/** `boot-N`, where N counts the changes announced so far. A page that holds another version than the server missed a change or a restart. */
	@Volatile
	var version = "$boot-0"
		private set

	/** The last failed build, resent to tabs that connect or reload while it is still failing. */
	@Volatile
	private var buildError: SseEvent? = null

	val failing get() = buildError != null

	fun buildFailed(log: String) {
		val event = SseEvent("build-error", log).also { buildError = it }
		broadcast(event)
	}

	/** Announces that the served files changed: after a successful build, or for an edit that needs none while no build error is showing. */
	fun changed(event: SseEvent) {
		buildError = null
		version = "$boot-${++changes}"
		broadcast(event)
	}

	/** Streams events to one tab until it disconnects, blocking its virtual thread. */
	fun serve(exchange: HttpExchange) {
		exchange.responseHeaders.set("Content-Type", "text/event-stream")
		exchange.responseHeaders.set("Cache-Control", "no-store")
		exchange.sendResponseHeaders(200, 0)
		/** The queue is registered before anything is written, so a tab that has received `hello` cannot miss a later event. */
		val queue = LinkedBlockingQueue<SseEvent>().also(clients::add)
		try {
			exchange.responseBody.use { out ->
				fun write(text: String) {
					out.write(text.toByteArray())
					out.flush()
				}
				write("retry: 300\n\n" + SseEvent("hello", version).frame() + buildError?.frame().orEmpty())
				while (true) write(queue.poll(HEARTBEAT_SECONDS, SECONDS)?.frame() ?: ": \n\n")
			}
		} catch (_: IOException) {
		} finally {
			clients -= queue
		}
	}

	private fun broadcast(event: SseEvent) = clients.forEach { it.offer(event) }

	private companion object {
		/** Keeps idle connections alive through proxies and lets the server notice a closed tab on the next write. */
		const val HEARTBEAT_SECONDS = 15L
	}
}
