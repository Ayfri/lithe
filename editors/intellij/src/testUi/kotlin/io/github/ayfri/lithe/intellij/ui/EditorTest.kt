package io.github.ayfri.lithe.intellij.ui

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.DeclarativeInlayRenderer
import com.intellij.driver.sdk.getHighlights
import com.intellij.driver.sdk.openFile
import com.intellij.driver.sdk.selectedTextEditor
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.waitForCodeAnalysis
import com.intellij.driver.sdk.waitForIndicators
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import com.intellij.ide.starter.ide.IDETestContext
import com.intellij.ide.starter.models.IdeInfo
import com.intellij.ide.starter.models.TestCase
import com.intellij.ide.starter.plugins.PluginConfigurator
import com.intellij.ide.starter.project.LocalProjectInfo
import com.intellij.ide.starter.runner.Starter
import com.intellij.tools.ide.starter.product.idea.ultimate.IdeaUltimate
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.appendText
import kotlin.io.path.copyTo
import kotlin.io.path.copyToRecursively
import kotlin.io.path.createDirectories
import kotlin.io.path.createParentDirectories
import kotlin.io.path.isRegularFile
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

/**
 * Starts an IDE with the plugin installed and drives it through the Driver. `./gradlew testUi` builds the plugin first and gives the path of its archive in
 * `path.to.build.plugin`. The screenshots go to the folder of the test under `out/ide-tests`, and what the editor shows to `build/reports/ui`.
 */
class EditorTest {
	@TempDir
	lateinit var projectDir: Path

	private val repository = Path(System.getProperty("user.dir")).resolve("../..").normalize()

	private fun context(name: String, project: Path): IDETestContext =
		Starter.newContext(name, TestCase(IdeInfo.IdeaUltimate, LocalProjectInfo(project)).withVersion(checkNotNull(System.getProperty("ide.test.version"))))
			.apply { PluginConfigurator(this).installPluginFromPath(Path(checkNotNull(System.getProperty("path.to.build.plugin")))) }
			.also { it.applyVMOptionsPatch { addSystemProperty("idea.trust.all.projects", true) } }

	@Test
	fun theComponentOpens() {
		@OptIn(kotlin.io.path.ExperimentalPathApi::class)
		repository.resolve("examples/features/bindings").copyToRecursively(projectDir, followLinks = false, overwrite = true)
		context("lithe-features-bindings", projectDir).runIdeWithDriver().useDriverAndCloseIde {
			waitForIndicators(5.minutes)
			openFile("src/Rating.lithe", singleProject())
			takeScreenshot("rating")
		}
	}

	/**
	 * A copy of the files git tracks in the repository, where `examples/todo` is a module of the Kotlin toolchain: what the editor shows on its components, the
	 * highlights with their descriptions and the inlays, and the documentation of a few names, for a person to read. A copy, since the IDE writes its `.idea`
	 * into the project it opens, and the first import of the whole repository takes more than the 10 minutes a run gets by default.
	 */
	@Test
	fun theTodoExampleShowsItsKotlin() {
		val tracked = ProcessBuilder("git", "ls-files", "-z").directory(repository.toFile()).start().inputStream.readAllBytes().decodeToString()
		for (file in tracked.split('\u0000').filter { it.isNotEmpty() }) {
			val source = repository.resolve(file)
			if (source.isRegularFile()) source.copyTo(projectDir.resolve(file).createParentDirectories(), overwrite = true)
		}
		val report = Path(System.getProperty("user.dir"), "build", "reports", "ui").createDirectories().resolve("todo.txt")
		report.writeText("")
		context("lithe-repository", projectDir).runIdeWithDriver(runTimeout = 45.minutes).useDriverAndCloseIde {
			waitForIndicators(30.minutes)
			for (file in listOf("ui/Stepper.lithe", "ui/TodoItem.lithe", "ui/Card.lithe", "App.lithe")) report.appendText(describe("examples/todo/src/$file"))
		}
	}

	/** Opens [path], waits for its analysis, and lists its highlights, with their severity and description, and its inlays. */
	private fun Driver.describe(path: String): String = buildString {
		val project = singleProject()
		openFile(path, project)
		val editor = checkNotNull(selectedTextEditor(project))
		val document = editor.getDocument()
		/** The server and the Kotlin of the file answer after the first pass, which a second one shows. */
		waitForCodeAnalysis(project, editor.getVirtualFile())
		Thread.sleep(15_000)
		waitForCodeAnalysis(project, editor.getVirtualFile())
		val text = document.getText()
		appendLine("== $path")
		for (info in withReadAction { getHighlights(document, project) }) {
			val highlighter = info.getHighlighter() ?: continue
			val start = highlighter.getStartOffset()
			appendLine("highlight ${info.getSeverity().getName()} ${text.substring(start, highlighter.getEndOffset())} @${document.getLineNumber(start) + 1}: ${info.getDescription()}")
		}
		/** A renderer is a proxy of the Driver, so its kind shows by which call answers: the declarative ones list their text, the others draw it. */
		for (inlay in editor.getInlayModel().getInlineElementsInRange(0, text.length)) {
			val renderer = cast(inlay.getRenderer(), DeclarativeInlayRenderer::class)
			val label = runCatching { renderer.getPresentationList().getEntries().joinToString("") { it.getText() } }.getOrDefault("(drawn)")
			appendLine("inlay ${document.getLineNumber(inlay.getOffset()) + 1}: $label")
		}
	}
}
