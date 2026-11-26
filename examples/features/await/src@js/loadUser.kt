import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import web.dom.document

/** The loads that wait, which the page's tests answer when they choose to through `window.answer(id, name)`. */
private val waiting: dynamic = js("(globalThis.waiting = {}, globalThis.answer = (id, name) => globalThis.waiting[id].shift()(name), globalThis.waiting)")

/** A load without a value, which waits like the user 50. */
suspend fun save() {
	loadUser(50)
}

suspend fun loadUser(id: Int): String = suspendCoroutine { continuation ->
	document.body.setAttribute("data-loads", (document.body.getAttribute("data-loads") ?: "") + "$id;")
	if (waiting[id] == null) waiting[id] = js("[]")
	waiting[id].push { name: String? ->
		if (name != null) continuation.resume(name) else continuation.resumeWithException(IllegalStateException("no user $id"))
	}
}
