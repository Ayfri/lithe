package io.github.ayfri.lithe.workspace

import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BuildCacheTest {
	private val root = Files.createTempDirectory("lithe-cache")
	private val cache = BuildCache(root)
	private var runs = 0

	private fun output(key: String, valid: Boolean = true) = cache.folder("step", key, valid = { valid }) {
		it.resolve("out.txt").writeText("run ${++runs}")
		true
	}

	@Test
	fun reusesTheOutputOfAKnownKey() {
		val first = assertNotNull(output("a"))
		assertEquals(first, output("a"))
		assertEquals("run 1", first.resolve("out.txt").readText())
		assertNotEquals(first, output("b"))
	}

	@Test
	fun rebuildsAnOutputItsCheckRejects() {
		output("a")
		assertEquals("run 2", assertNotNull(output("a", valid = false)).resolve("out.txt").readText())
	}

	@Test
	fun keepsNothingOfAFailedStep() {
		assertNull(cache.folder("step", "a") { it.resolve("partial.txt").writeText("half").let { false } })
		assertFalse(root.resolve("step/a").exists())
		assertEquals(emptyList(), root.resolve("step").listDirectoryEntries())
	}

	@Test
	fun keepsTheLatestOutputsOfEachStep() {
		repeat(12) { output("key$it") }
		assertEquals(8, root.resolve("step").listDirectoryEntries().size)
		assertEquals(true, root.resolve("step/key11").exists())
	}

	@Test
	fun producesAKeyOnceForParallelBuilds() {
		val produced = AtomicInteger()
		val folders = (1..8).toList().parallelStream().map {
			BuildCache(root).folder("step", "a") { _ -> Thread.sleep(50).let { produced.incrementAndGet() > 0 } }
		}.toList()
		assertEquals(1, produced.get())
		assertEquals(1, folders.distinct().size)
	}

	@Test
	fun separatesTheValuesOfAKey() {
		assertNotEquals(contentKey { add("ab", "c") }, contentKey { add("a", "bc") })
		val file = Files.createTempFile("lithe", ".kt").apply { writeText("val a = 1") }
		val before = contentKey { file(file, "a.kt") }
		file.writeText("val a = 2")
		assertNotEquals(before, contentKey { file(file, "a.kt") })
	}
}
