import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/** The load waits until the page's tests answer it through `window.answer(label)`. */
suspend fun loadLabel(): String = suspendCoroutine { continuation ->
	val global: dynamic = js("globalThis")
	global.answer = { label: String -> continuation.resume(label) }
}
