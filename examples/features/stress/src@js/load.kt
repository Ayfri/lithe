import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/** The loads that wait, which the tests answer when they choose to through `window.answer(id, name)`. */
private val waiting: dynamic = js("(globalThis.waiting = {}, globalThis.answer = (id, name) => globalThis.waiting[id].shift()(name), globalThis.waiting)")

suspend fun load(id: Int): String = suspendCoroutine { continuation ->
	if (waiting[id] == null) waiting[id] = js("[]")
	waiting[id].push { name: String -> continuation.resume(name) }
}
