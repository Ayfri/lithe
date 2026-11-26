package io.github.ayfri.lithe.devserver

import java.nio.file.Path

/**
 * Collects changed paths until none has changed for [quietNanos] (trailing debounce), so an editor save that writes a temp file and renames it
 * becomes one batch. The clock is passed in to keep it testable, and the class is only used from the watcher thread, so it has no synchronization.
 */
class ChangeBatch(private val quietNanos: Long) {
	private val paths = LinkedHashSet<Path>()
	private var lastAdd = 0L

	fun add(path: Path, now: Long) {
		paths.add(path)
		lastAdd = now
	}

	/** Nanoseconds until the batch is quiet, or null when it is empty. */
	fun remainingNanos(now: Long): Long? = if (paths.isEmpty()) null else (lastAdd + quietNanos - now).coerceAtLeast(0)

	/** Returns and clears the batch once nothing was added for the quiet period, else null. */
	fun drainIfQuiet(now: Long): Set<Path>? {
		if (paths.isEmpty() || now - lastAdd < quietNanos) return null
		return paths.toSet().also { paths.clear() }
	}
}
