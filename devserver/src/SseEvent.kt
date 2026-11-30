package io.github.ayfri.lithe.devserver

import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.name

/** One server-sent event: `hello`, `building`, `build-error`, `css` or `reload`. */
data class SseEvent(val name: String, val data: String) {
	/** `lines()` also splits on a lone CR, which ends an SSE line too, so no raw CR can reach the stream. */
	fun frame() = buildString {
		append("event: ").append(name).append('\n')
		for (line in data.lines()) append("data: ").append(line).append('\n')
		append('\n')
	}
}

/** A change set made only of stylesheets becomes a `css` event with the file names, anything else a full `reload`. */
internal fun changeEvent(changed: Set<Path>) =
	if (changed.all { it.extension.equals("css", ignoreCase = true) }) SseEvent("css", changed.map { it.name }.distinct().sorted().joinToString("\n"))
	else SseEvent("reload", "")
