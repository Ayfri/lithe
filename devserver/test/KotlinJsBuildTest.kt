package io.github.ayfri.lithe.devserver

import io.github.ayfri.lithe.builder.KotlinJsBuild
import io.github.ayfri.lithe.builder.Toolchain
import io.github.ayfri.lithe.workspace.loadModules
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Builds a copy of the `hello` example and of the `runtime` module it depends on with the real toolchain and compiler, which makes it slow (the first build
 * links every library) and dependent on the toolchain cache. It is skipped when the toolchain wrapper or the libraries of a previous toolchain build
 * are missing. Tests run from the module directory.
 */
@Tag("toolchain")
class KotlinJsBuildTest {
	private val repo = Path.of("..").toAbsolutePath().normalize()
	private val project = Files.createTempDirectory("lithe-build")
	private lateinit var build: KotlinJsBuild

	@AfterTest
	fun close() {
		if (this::build.isInitialized) build.destroy()
		/** Hundreds of megabytes of klibs and linked files. */
		project.toFile().deleteRecursively()
	}

	private fun start(): KotlinJsBuild {
		val wrapper = repo.resolve(if (System.getProperty("os.name").startsWith("Windows")) "kotlin.bat" else "kotlin")
		assumeTrue(Files.isRegularFile(wrapper) && Files.isDirectory(repo.resolve("examples/hello")), "No toolchain project at $repo")
		for (name in listOf("kotlin", "kotlin.bat", "kotlin.module-template.yaml")) repo.resolve(name).toFile().copyTo(project.resolve(name).toFile())
		for (module in listOf("runtime", "examples/hello")) repo.resolve(module).toFile().copyRecursively(project.resolve(module).toFile())
		project.resolve("project.yaml").writeText("modules:\n  - examples/hello\n  - runtime\n")
		val options = DevServerOptions.parse(listOf("--module", "examples/hello", "--project", project.toString()), project)
		assumeTrue(Files.isDirectory(options.toolchainCache.resolve(".m2.cache")), "No toolchain cache at ${options.toolchainCache}")
		return KotlinJsBuild(
			loadModules(options.moduleDir!!),
			options.projectDir.resolve("build/lithe-dev/hello"),
			Toolchain(options.wrapper, options.projectDir),
			options.toolchainCache.resolve(".m2.cache"),
		).also { build = it }
	}

	@Test
	fun buildsLinksAndRebuildsOnlyWhatChanged() {
		val build = start()
		val entry = build.output.resolve("hello.mjs")
		val counter = project.resolve("examples/hello/src/Counter.kt")

		val first = build.run()
		assertTrue(first.ok, first.log)
		assertContains(entry.readText(), "Hello from Lithe")

		val unchanged = build.run()
		assertTrue(unchanged.ok, unchanged.log)
		assertTrue(unchanged.millis < 1_000, "Nothing changed but the build took ${unchanged.millis} ms")

		counter.writeText(counter.readText().replace("Hello from Lithe", "Hello again"))
		val edited = build.run()
		assertTrue(edited.ok, edited.log)
		assertContains(entry.readText(), "Hello again")
		assertFalse("Hello from Lithe" in entry.readText())

		counter.writeText(counter.readText() + "\nval broken: Int = \"text\"\n")
		val broken = build.run()
		assertFalse(broken.ok)
		assertContains(broken.log, "Counter.kt")

		counter.writeText(counter.readText().substringBefore("\nval broken"))
		assertEquals(true, build.run().ok)
	}
}
