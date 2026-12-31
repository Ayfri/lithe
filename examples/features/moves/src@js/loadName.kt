import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/** The loads that wait, which the page's tests answer when they choose to through `window.answer(name)`, the oldest first. */
private val waiting: dynamic = js("(globalThis.waiting = [], globalThis.answer = name => globalThis.waiting.shift()(name), globalThis.waiting)")

suspend fun loadName(): String = suspendCoroutine { continuation ->
	waiting.push { name: String -> continuation.resume(name) }
}
