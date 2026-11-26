package io.github.ayfri.lithe.devserver

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StaticFilesTest {
	private val base = Files.createTempDirectory("lithe-static")
	private val site = base.resolve("site").createDirectories()
	private val files = StaticFiles(listOf(site))

	init {
		base.resolve("secret.txt").writeText("secret")
		site.resolve("app.js").writeText("1")
		site.resolve("index.html").writeText("<html>")
		site.resolve("empty").createDirectories()
		site.resolve("docs").createDirectories().resolve("index.html").writeText("<html>")
		base.resolve("site-secret").createDirectories().resolve("x").writeText("secret")
	}

	@Test
	fun fileAndDirectoryIndexResolve() {
		assertEquals(site.resolve("app.js").toRealPath(), files.resolve("/app.js"))
		assertEquals(site.resolve("index.html").toRealPath(), files.resolve("/"))
		assertEquals(site.resolve("docs/index.html").toRealPath(), files.resolve("/docs/"))
	}

	@Test
	fun missingFileAndDirectoryWithoutIndexAreNull() {
		assertNull(files.resolve("/nope.js"))
		assertNull(files.resolve("/empty"))
	}

	@Test
	fun pathsOutsideTheRootAreNull() {
		listOf("/../secret.txt", "/a/../../secret.txt", "/..\\secret.txt", "/${base.resolve("secret.txt")}", "/app.js\u0000", "/../site-secret/x").forEach {
			assertNull(files.resolve(it), it)
		}
	}

	@Test
	fun firstRootWithTheFileWins() {
		val other = base.resolve("other").createDirectories()
		other.resolve("app.js").writeText("2")
		other.resolve("extra.js").writeText("3")
		val both = StaticFiles(listOf(site, other))
		assertEquals(site.resolve("app.js").toRealPath(), both.resolve("/app.js"))
		assertEquals(other.resolve("extra.js").toRealPath(), both.resolve("/extra.js"))
	}

	@Test
	fun rootThatDoesNotExistYetIsNull() {
		assertNull(StaticFiles(listOf(Path.of("missing-root"))).resolve("/index.html"))
	}
}
