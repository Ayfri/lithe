package io.github.ayfri.lithe.builder

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals

class KlibsTest {
	private val cache = Files.createTempDirectory("lithe-klibs")

	private fun library(group: String, artifact: String, version: String, extension: String = "klib"): Path {
		val dir = cache.resolve("${group.replace('.', '/')}/$artifact/$version").createDirectories()
		return dir.resolve("$artifact-$version.$extension").also { it.writeText("") }
	}

	private fun klibs(tree: String, excluded: Set<String> = emptySet()) = librariesOf(tree, cache, "klib", excluded)

	@Test
	fun resolvedVersionWinsOverTheRequestedOne() {
		val resolved = library("org.jetbrains.kotlin", "kotlin-stdlib-js", "2.4.21")
		library("org.jetbrains.kotlin", "kotlin-stdlib-js", "2.3.20")
		val tree = "╰─── org.jetbrains.kotlin:kotlin-stdlib-js:2.3.20 -> 2.4.21"
		assertEquals(listOf(resolved), klibs(tree))
	}

	@Test
	fun onlyCoordinatesWithAFileOfTheExtensionAreKept() {
		val runtime = library("androidx.compose.runtime", "runtime-js", "1.12.1")
		val jar = library("androidx.compose.runtime", "runtime-desktop", "1.12.1", "jar")
		val tree = """
			├─── runtime:js:org.jetbrains.compose.runtime:runtime:1.12.1
			│    ╰─── androidx.compose.runtime:runtime-js:1.12.1
			│    ╰─── androidx.compose.runtime:runtime-desktop:1.12.1
			│    ╰─── org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0
		""".trimIndent()
		assertEquals(listOf(runtime), klibs(tree))
		assertEquals(listOf(jar), librariesOf(tree, cache, "jar"))
	}

	@Test
	fun excludedArtifactsAreSkippedWithTheirSubtree() {
		val stdlib = library("org.jetbrains.kotlin", "kotlin-stdlib-js", "2.4.21")
		val resources = library("org.jetbrains.compose.components", "components-resources-js", "1.12.1")
		val ui = library("org.jetbrains.compose.ui", "ui-js", "1.12.1")
		val tree = """
			├─── org.jetbrains.compose.components:components-resources-js:1.12.1
			│    ├─── org.jetbrains.compose.ui:ui-js:1.12.1
			│    │    ╰─── org.jetbrains.compose.ui:ui-text-js:1.12.1
			│    ╰─── org.jetbrains.kotlin:kotlin-stdlib-js:2.4.21
			╰─── org.jetbrains.kotlin:kotlin-stdlib-js:2.4.21
		""".trimIndent()
		assertEquals(listOf(stdlib), klibs(tree, setOf("components-resources-js")))
		assertEquals(listOf(resources, ui, stdlib), klibs(tree))
	}

	@Test
	fun aLibraryAfterAnExcludedSubtreeIsKept() {
		val runtime = library("androidx.compose.runtime", "runtime-js", "1.12.1")
		library("org.jetbrains.compose.components", "components-resources-js", "1.12.1")
		val tree = """
			├─── Module hello
			│    ╰─── org.jetbrains.compose.components:components-resources-js:1.12.1
			│         ╰─── org.jetbrains.compose.ui:ui-js:1.12.1
			├─── Module runtime
			│    ╰─── androidx.compose.runtime:runtime-js:1.12.1
		""".trimIndent()
		assertEquals(listOf(runtime), klibs(tree, setOf("components-resources-js")))
	}

	@Test
	fun aLibraryListedTwiceIsReturnedOnce() {
		val atomicfu = library("org.jetbrains.kotlinx", "atomicfu-js", "0.28.0")
		val tree = "├─── org.jetbrains.kotlinx:atomicfu-js:0.25.0 -> 0.28.0\n╰─── org.jetbrains.kotlinx:atomicfu-js:0.28.0 (*)"
		assertEquals(listOf(atomicfu), klibs(tree))
	}
}
