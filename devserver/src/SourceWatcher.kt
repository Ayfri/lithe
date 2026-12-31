package io.github.ayfri.lithe.devserver

import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.nio.file.StandardWatchEventKinds.ENTRY_DELETE
import java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY
import java.nio.file.StandardWatchEventKinds.OVERFLOW
import java.nio.file.WatchKey
import java.util.concurrent.TimeUnit.NANOSECONDS
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.time.Duration

/**
 * Watches every directory under [dirs] and calls [onBatch] with the changed paths once they stop changing for [quiet].
 * Directories are registered one by one because the recursive mode of the Windows watcher is not portable. [run] blocks until [close].
 */
class SourceWatcher(dirs: List<Path>, quiet: Duration, private val onBatch: (Set<Path>) -> Unit) : AutoCloseable {
	private val service = FileSystems.getDefault().newWatchService()
	private val batch = ChangeBatch(quiet.inWholeNanoseconds)

	init {
		dirs.forEach(::registerTree)
	}

	fun run() {
		try {
			while (true) {
				val wait = batch.remainingNanos(System.nanoTime())
				val key = if (wait == null) service.take() else service.poll(wait, NANOSECONDS)
				key?.let(::collect)
				batch.drainIfQuiet(System.nanoTime())?.let(onBatch)
			}
		} catch (_: ClosedWatchServiceException) {
		}
	}

	override fun close() = service.close()

	private fun registerTree(root: Path) {
		Files.walk(root).use { tree -> tree.filter { it.isDirectory() }.forEach { it.register(service, ENTRY_CREATE, ENTRY_MODIFY, ENTRY_DELETE) } }
	}

	/** A new directory can vanish or hold unreadable entries before it is registered: it still counts as a change, and a vanished one gets its delete event. */
	private fun registerNew(dir: Path) {
		try {
			registerTree(dir)
		} catch (_: IOException) {
		} catch (_: UncheckedIOException) {
		}
	}

	private fun collect(key: WatchKey) {
		val dir = key.watchable() as Path
		for (event in key.pollEvents()) {
			val now = System.nanoTime()
			if (event.kind() == OVERFLOW) {
				/** A folder created among the lost events would never be watched. A folder watched already keeps its key. */
				registerNew(dir)
				batch.add(dir, now)
				continue
			}
			val path = dir.resolve(event.context() as Path)
			if (isEditorTemp(path.name)) continue
			/** Windows reports a modified subdirectory on its parent each time a file in it changes, which would turn every CSS edit into a reload. */
			if (event.kind() == ENTRY_MODIFY && path.isDirectory()) continue
			if (event.kind() == ENTRY_CREATE && path.isDirectory()) registerNew(path)
			batch.add(path, now)
		}
		key.reset()
	}
}

private val EDITOR_TEMP = Regex("""^(4913|#.*#|\.#.*)$|~$|___jb_|\.sw[a-p]$""")

/**
 * Editors save through a temp file and a rename, so these names are skipped: only the final name must count as a change (a CSS edit stays a CSS swap).
 * They are the IntelliJ `___jb_tmp___` and `___jb_old___` files, backups ending in `~`, Emacs lock and autosave files, and the Vim swap files and its `4913` probe.
 */
internal fun isEditorTemp(name: String) = EDITOR_TEMP.containsMatchIn(name)
