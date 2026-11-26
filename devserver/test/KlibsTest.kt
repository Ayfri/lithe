package io.github.ayfri.lithe.devserver

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals

class KlibsTest {
	private val cache = Files.createTempDirectory("lithe-klibs")

	private fun klib(group: String, artifact: String, version: String): Path {
		val dir = cache.resolve("${group.replace('.', '/')}/$artifact/$version").createDirectories()
		return dir.resolve("$artifact-$version.klib").also { it.writeText("") }
	}

	@Test
	fun resolvedVersionWinsOverTheRequestedOne() {
		val resolved = klib("org.jetbrains.kotlin", "kotlin-stdlib-js", "2.4.20")
		klib("org.jetbrains.kotlin", "kotlin-stdlib-js", "2.3.20")
		val tree = "╰─── org.jetbrains.kotlin:kotlin-stdlib-js:2.3.20 -> 2.4.20"
		assertEquals(listOf(resolved), klibsOf(tree, cache))
	}

	@Test
	fun onlyCoordinatesWithAKlibInTheCacheAreKept() {
		val runtime = klib("androidx.compose.runtime", "runtime-js", "1.12.1")
		val tree = """
			├─── runtime:js:org.jetbrains.compose.runtime:runtime:1.12.1
			│    ╰─── androidx.compose.runtime:runtime-js:1.12.1
			│    ╰─── org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0
		""".trimIndent()
		assertEquals(listOf(runtime), klibsOf(tree, cache))
	}

	@Test
	fun excludedArtifactsAreSkippedWithTheirSubtree() {
		val stdlib = klib("org.jetbrains.kotlin", "kotlin-stdlib-js", "2.4.20")
		val resources = klib("org.jetbrains.compose.components", "components-resources-js", "1.12.1")
		val ui = klib("org.jetbrains.compose.ui", "ui-js", "1.12.1")
		val tree = """
			├─── org.jetbrains.compose.components:components-resources-js:1.12.1
			│    ├─── org.jetbrains.compose.ui:ui-js:1.12.1
			│    │    ╰─── org.jetbrains.compose.ui:ui-text-js:1.12.1
			│    ╰─── org.jetbrains.kotlin:kotlin-stdlib-js:2.4.20
			╰─── org.jetbrains.kotlin:kotlin-stdlib-js:2.4.20
		""".trimIndent()
		assertEquals(listOf(stdlib), klibsOf(tree, cache, setOf("components-resources-js")))
		assertEquals(listOf(resources, ui, stdlib), klibsOf(tree, cache))
	}

	@Test
	fun aLibraryAfterAnExcludedSubtreeIsKept() {
		val runtime = klib("androidx.compose.runtime", "runtime-js", "1.12.1")
		klib("org.jetbrains.compose.components", "components-resources-js", "1.12.1")
		val tree = """
			├─── Module hello
			│    ╰─── org.jetbrains.compose.components:components-resources-js:1.12.1
			│         ╰─── org.jetbrains.compose.ui:ui-js:1.12.1
			├─── Module runtime
			│    ╰─── androidx.compose.runtime:runtime-js:1.12.1
		""".trimIndent()
		assertEquals(listOf(runtime), klibsOf(tree, cache, setOf("components-resources-js")))
	}

	@Test
	fun aLibraryListedTwiceIsReturnedOnce() {
		val atomicfu = klib("org.jetbrains.kotlinx", "atomicfu-js", "0.28.0")
		val tree = "├─── org.jetbrains.kotlinx:atomicfu-js:0.25.0 -> 0.28.0\n╰─── org.jetbrains.kotlinx:atomicfu-js:0.28.0 (*)"
		assertEquals(listOf(atomicfu), klibsOf(tree, cache))
	}
}
