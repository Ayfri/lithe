package io.github.ayfri.lithe.devserver

import io.github.ayfri.lithe.builder.SiteBuild
import io.github.ayfri.lithe.builder.Toolchain
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The development build of a site with the real toolchain, on a copy of the runtime and a module written here. */
@Tag("toolchain")
class SiteBuildTest {
	/** The toolchain runs tests from the module directory. */
	private val repo = Path.of("").toAbsolutePath().let { if (it.resolve("examples").toFile().isDirectory) it else it.parent }
	private val project = Files.createTempDirectory("lithe-site")
	private var build: SiteBuild? = null

	@AfterTest
	fun close() {
		build?.destroy()
		/** Hundreds of megabytes of klibs and classes. */
		project.toFile().deleteRecursively()
	}

	private fun write(path: String, text: String) = project.resolve(path).also { it.parent.createDirectories() }.writeText(text)

	private fun start(renderTimeout: Duration? = null): SiteBuild {
		val wrapper = repo.resolve(if (System.getProperty("os.name").startsWith("Windows")) "kotlin.bat" else "kotlin")
		assumeTrue(Files.isRegularFile(wrapper) && Files.isDirectory(repo.resolve("runtime")), "No toolchain project at $repo")
		for (name in listOf("kotlin", "kotlin.bat", "kotlin.module-template.yaml")) repo.resolve(name).toFile().copyTo(project.resolve(name).toFile())
		repo.resolve("runtime").toFile().copyRecursively(project.resolve("runtime").toFile())
		write("project.yaml", "modules:\n  - site\n  - runtime\n")
		write(
			"site/module.yaml",
			"product:\n  type: kmp/lib\n  platforms: [jvm, js]\n\napply:\n  - ../kotlin.module-template.yaml\n\ndependencies:\n  - ../runtime\n",
		)
		write("site/resources/index.html", "<!doctype html><html><head></head><body><main id=\"app\">{{lithe.app}}</main></body></html>")
		write("site/src/App.lithe", "<script kotlin>\n\tvar count by state(0)\n</script>\n\n<button onclick { count++ }>First {count}</button>\n")
		return open(renderTimeout)
	}

	/** A build of the project [start] wrote, a second one standing for a dev server started again. */
	private fun open(renderTimeout: Duration? = null): SiteBuild {
		val options = DevServerOptions.parse(listOf("--module", "site", "--project", project.toString()), project)
		assumeTrue(Files.isDirectory(options.toolchainCache.resolve(".m2.cache")), "No toolchain cache at ${options.toolchainCache}")
		assertTrue(options.site)
		val toolchain = Toolchain(options.wrapper, options.projectDir)
		val cache = options.toolchainCache.resolve(".m2.cache")
		return SiteBuild(options.moduleDir!!, options.projectDir, toolchain, cache, sourceMaps = true, release = false, renderTimeout = renderTimeout).also {
			build = it
			assertTrue(options.roots == listOf(it.dist), "${options.roots}")
		}
	}

	@Test
	fun aPageWhoseAppNeedsNoBrowserHydratesItsIslandsAndTakesTheirTextsFromTables() {
		val build = start()
		write("site/src/App.lithe", "<h1>Static text</h1>\n<Counter start={2} />\n")
		write(
			"site/src/Counter.lithe",
			"<script kotlin>\n\tprop val start: Int = 0\n\tvar count by state(start)\n</script>\n\n<button onclick { count++ }>Count {count}</button>\n",
		)
		val counter = project.resolve("site/src/Counter.lithe")
		val page = build.dist.resolve("index.html")

		val first = build.run()
		assertTrue(first.ok, first.log)
		assertContains(first.log, "The page hydrates 1 islands: Counter.")
		assertContains(page.readText(), "<!--lithe:Counter {\"start\":2}--><button>Count 2</button><!--/lithe-->")
		assertContains(page.readText(), "src=\"/app.mjs\"")
		assertTrue(build.dist.resolve("app.mjs").exists())

		/** An island reads its texts from the tables like any component, so changing one compiles nothing. */
		counter.writeText(counter.readText().replace("Count", "Total"))
		val retexted = build.run()
		assertTrue(retexted.ok, retexted.log)
		assertFalse("compile js" in retexted.log || "link js" in retexted.log, retexted.log)
		assertContains(page.readText(), "<!--lithe:Counter {\"start\":2}--><button>Total 2</button><!--/lithe-->")

		/** Without anything that needs the browser left, the page is static. */
		write("site/src/App.lithe", "<h1>Static text</h1>\n<Counter />\n")
		counter.writeText("<button>Plain</button>\n")
		val static = build.run()
		assertTrue(static.ok, static.log)
		assertContains(static.log, "The page is static")
		assertFalse("app.mjs" in page.readText())
	}

	/** A dev server started again links from the cache the last one left, which names the client after its module: the page still loads `/app.mjs`. */
	@Test
	fun aBuildStartedAgainStillWritesTheEntryOfTheClient() {
		val first = start()
		assertTrue(first.run().ok)
		first.destroy()
		build = null
		val again = open()
		val result = again.run()
		assertTrue(result.ok, result.log)
		assertContains(again.dist.resolve("index.html").readText(), "src=\"/app.mjs\"")
		assertTrue(again.dist.resolve("app.mjs").exists(), result.log)
	}

	@Test
	fun buildsAPageAndRebuildsOnlyWhatChanged() {
		val build = start()
		val app = project.resolve("site/src/App.lithe")
		val page = build.dist.resolve("index.html")

		val first = build.run()
		assertTrue(first.ok, first.log)
		assertContains(page.readText(), "First 0")
		assertContains(page.readText(), "src=\"/app.mjs\"")
		assertTrue(build.dist.resolve("app.mjs").exists())

		val unchanged = build.run()
		assertTrue(unchanged.ok, unchanged.log)
		assertFalse("compile js" in unchanged.log || "link js" in unchanged.log, unchanged.log)

		/** The texts of the markup are read from tables, so their edit compiles nothing and both the page and the client get the new ones. */
		app.writeText(app.readText().replace("First", "Say &lt;\\ \"Second\""))
		val retexted = build.run()
		assertTrue(retexted.ok, retexted.log)
		assertFalse("compile js" in retexted.log || "link js" in retexted.log, retexted.log)
		assertContains(page.readText(), "Say &lt;\\ \"Second\" 0</button>")
		assertContains(page.readText(), "\"Say \\u003c\\\\ \\\"Second\\\" \"")

		app.writeText(app.readText().replace("Say &lt;\\ \"Second\"", "Second").replace("count++", "count += 2"))
		val edited = build.run()
		assertTrue(edited.ok, edited.log)
		assertContains(page.readText(), "Second 0")
		assertContains(edited.log, "compile js site")
		assertFalse("compile js runtime" in edited.log, edited.log)

		write("site/src/Extra.lithe", "<p>extra</p>\n")
		assertTrue(build.run().ok)
		val generated = project.resolve("build/lithe-dev/site/generated/js/site/Extra.lithe.kt")
		assertTrue(generated.exists())
		Files.delete(project.resolve("site/src/Extra.lithe"))
		assertTrue(build.run().ok)
		assertFalse(generated.exists())

		app.writeText(app.readText().replace("{count}</button>", "{missing}</button>"))
		val broken = build.run()
		assertFalse(broken.ok)
		assertContains(broken.log, "site/src/App.lithe:5:")
		assertContains(page.readText(), "Second 0")

		/** The client linked before the broken edit doesn't match the code anymore, so a text edit with the fix still compiles. */
		app.writeText(app.readText().replace("{missing}", "{count}").replace("Second", "Third"))
		val fixed = build.run()
		assertTrue(fixed.ok, fixed.log)
		assertContains(page.readText(), "Third 0")

		app.writeText(app.readText() + "\n<style>\n\tbutton { color: red; }\n</style>\n")
		assertTrue(build.run().ok)
		/** The CSS is read from the tables too, so a style edit that scopes the same elements leaves the Kotlin as it was. */
		val jvm = project.resolve("build/lithe-dev/site/generated/jvm/site/App.lithe.kt")
		val styled = jvm.readText()
		app.writeText(app.readText().replace("red", "blue"))
		val restyled = build.run()
		assertEquals(setOf(build.dist.resolve("app.css")), restyled.served, restyled.log)
		assertEquals(styled, jvm.readText())
		assertFalse("compile js" in restyled.log, restyled.log)
		assertContains(build.dist.resolve("app.css").readText(), "color:blue")

		val asset = project.resolve("site/resources/extra.css")
		asset.writeText("body {}")
		assertTrue(build.serve(setOf(asset)))
		assertEquals("body {}", build.dist.resolve("extra.css").readText())
		assertFalse(build.serve(setOf(asset, app)))
		assertFalse(build.serve(setOf(project.resolve("site/resources/index.html"))))

		Files.delete(asset)
		val removed = build.run()
		assertFalse(build.dist.resolve("extra.css").exists())
		assertEquals(setOf(build.dist), removed.served, removed.log)
	}

	@Test
	fun aRenderThatNeverEndsFailsTheBuildAfterTheTimeout() {
		val build = start(renderTimeout = 2.seconds)
		write("site/src/App.lithe", "<script kotlin>\n\timport kotlin.coroutines.suspendCoroutine\n</script>\n\n@await (val x = suspendCoroutine<String> { }) { <p>{x}</p> }\n")
		val result = build.run()
		assertFalse(result.ok, result.log)
		assertContains(result.log, "didn't end within 2s")
		assertContains(result.log, "\tat ")
	}
}
