package io.github.ayfri.lithe.devserver

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class SourceWatcherTest {
	@Test
	fun editorTempFilesAreSkipped() {
		listOf(
			"style.css___jb_tmp___", "style.css___jb_old___", "style.css~", ".#style.css", "#style.css#", ".style.css.swp", ".style.css.swo", "4913",
		).forEach { assertTrue(isEditorTemp(it), it) }
	}

	@Test
	fun realFilesAreKept() {
		listOf("style.css", "main.swift", "49130", "a#b#", "style.sw", "notes#.md").forEach { assertFalse(isEditorTemp(it), it) }
	}

	/** The wait is long because the watcher of macOS polls every 10 s, the JVM and Windows watchers answer within the debounce. */
	private fun LinkedBlockingQueue<Set<Path>>.next() = assertNotNull(poll(30, SECONDS), "No batch within 30 s")

	@Test
	fun editingAFileInASubdirectoryReportsOnlyThatFile() {
		val root = Files.createTempDirectory("lithe-watch")
		val css = root.resolve("resources").createDirectories().resolve("style.css").also { it.writeText("a") }
		val batches = LinkedBlockingQueue<Set<Path>>()
		SourceWatcher(listOf(root), 100.milliseconds, batches::add).use { watcher ->
			Thread.ofVirtual().start(watcher::run)
			css.writeText("b")
			assertEquals(setOf(css), batches.next())
		}
	}

	/** The queue of a directory holds 512 events, then loses the ones that follow, the creation of a folder included. */
	@Test
	fun aFolderCreatedWhileEventsOverflowedIsWatched() {
		val root = Files.createTempDirectory("lithe-watch")
		val batches = LinkedBlockingQueue<Set<Path>>()
		SourceWatcher(listOf(root), 100.milliseconds, batches::add).use { watcher ->
			repeat(600) { root.resolve("$it.txt").writeText("a") }
			val created = root.resolve("late").createDirectories()
			/** A thread of the JDK fills the queue, which must be full before the watcher empties it. */
			Thread.sleep(1000)
			Thread.ofVirtual().start(watcher::run)
			assertTrue(root in batches.next())
			val file = created.resolve("style.css")
			file.writeText("a")
			assertEquals(setOf(file), batches.next())
		}
	}

	@Test
	fun filesInANewSubdirectoryAreWatched() {
		val root = Files.createTempDirectory("lithe-watch")
		val batches = LinkedBlockingQueue<Set<Path>>()
		SourceWatcher(listOf(root), 100.milliseconds, batches::add).use { watcher ->
			Thread.ofVirtual().start(watcher::run)
			val created = root.resolve("new").createDirectories()
			assertEquals(setOf(created), batches.next())
			val file = created.resolve("style.css")
			file.writeText("a")
			assertEquals(setOf(file), batches.next())
		}
	}
}
