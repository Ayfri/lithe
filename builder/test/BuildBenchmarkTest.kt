package io.github.ayfri.lithe.builder

import org.junit.jupiter.api.Assumptions.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertTrue

private const val WARMUPS = 2
private const val SAMPLES = 10

private val PHASE = Regex("(?m)^(compile lithe|compile jvm|compile js|link js|minify|render)(?: [\\w-]+)?: (\\d+) ms")

/**
 * Times production site builds of `markup` and `todo` in one JVM, with an edit to the app before each one, with `LITHE_BENCH` set. Prints the median of
 * the whole build and of each phase of its log, on a copy of the two apps and of the runtime, so it starts with an empty build cache.
 */
class BuildBenchmarkTest {
	@Test
	fun buildSites() {
		assumeTrue(System.getenv("LITHE_BENCH") != null, "Set LITHE_BENCH to run the benchmarks")
		val repository = Path.of("").toAbsolutePath().let { if (Files.isDirectory(it.resolve("examples"))) it else it.parent }
		val project = Files.createTempDirectory("lithe-build-benchmark")
		val modules = listOf("runtime", "examples/features/markup", "examples/todo")
		try {
			for (name in listOf("kotlin", "kotlin.bat", "kotlin.module-template.yaml")) repository.resolve(name).toFile().copyTo(project.resolve(name).toFile())
			for (module in modules) repository.resolve(module).toFile().copyRecursively(project.resolve(module).also { it.parent.createDirectories() }.toFile())
			project.resolve("project.yaml").writeText(modules.joinToString("", "modules:\n") { "  - $it\n" })
			val toolchain = Toolchain(toolchainWrapper(project), project)
			val cache = defaultToolchainCache().resolve(".m2.cache")
			for (module in modules.drop(1)) {
				val build = SiteBuild(project.resolve(module), project, toolchain, cache)
				val app = project.resolve("$module/src/App.lithe")
				val original = app.readText()
				val samples = List(WARMUPS + SAMPLES) { round ->
					app.writeText("$original\n<p>round $round</p>\n")
					val result = build.run()
					assertTrue(result.ok, result.log)
					/** The phases that run once per module add up. */
					val phases = PHASE.findAll(result.log).groupBy({ it.groupValues[1] }, { it.groupValues[2].toLong() })
					phases.mapValues { it.value.sum() } + ("total" to result.millis)
				}.drop(WARMUPS)
				build.destroy()
				val medians = samples.first().keys.joinToString { phase ->
					val sorted = samples.map { it.getValue(phase) }.sorted()
					"$phase ${(sorted[(SAMPLES - 1) / 2] + sorted[SAMPLES / 2]) / 2} ms"
				}
				println("Build ${module.substringAfterLast('/')}, $SAMPLES builds: $medians; total ${samples.minOf { it.getValue("total") }} to ${samples.maxOf { it.getValue("total") }} ms")
			}
		} finally {
			project.toFile().deleteRecursively()
		}
	}
}
