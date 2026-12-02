package io.github.ayfri.lithe.intellij.ui

import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.openEditor
import com.intellij.driver.sdk.selectedTextEditor
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.waitForCodeAnalysis
import com.intellij.driver.sdk.waitForIndicators
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import com.intellij.ide.starter.models.IdeInfo
import com.intellij.ide.starter.models.TestCase
import com.intellij.ide.starter.plugins.PluginConfigurator
import com.intellij.ide.starter.project.LocalProjectInfo
import com.intellij.ide.starter.runner.Starter
import com.intellij.tools.ide.starter.product.idea.ultimate.IdeaUltimate
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.createParentDirectories
import kotlin.io.path.isRegularFile
import kotlin.io.path.writeText
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

@Remote("java.awt.Component")
interface AwtComponent {
	fun getWidth(): Int

	fun getHeight(): Int

	fun paint(graphics: AwtGraphics)
}

@Remote("javax.swing.SwingUtilities")
interface Swing {
	fun getRoot(component: AwtComponent): AwtComponent
}

@Remote("com.intellij.ide.DataManager")
interface DataManagerRef {
	fun getInstance(): DataManagerRef

	fun getDataContext(component: AwtComponent): DataContextRef
}

@Remote("com.intellij.openapi.actionSystem.DataContext")
interface DataContextRef

@Remote("com.intellij.openapi.Disposable")
interface DisposableRef

@Remote("com.intellij.openapi.vfs.LocalFileSystem")
interface LocalFileSystemRef {
	fun getInstance(): LocalFileSystemRef

	fun refreshAndFindFileByPath(path: String): com.intellij.driver.sdk.VirtualFile?
}

/** What **Quick Documentation** runs once its action is enabled: the popup of the targets of the editor at its caret. */
@Remote("com.intellij.lang.documentation.ide.impl.DocumentationManager")
interface DocumentationManagerRef {
	fun actionPerformed(dataContext: DataContextRef, popupDependencies: DisposableRef?, contextDependencies: DisposableRef?)
}

@Remote("java.awt.Graphics2D")
interface AwtGraphics {
	fun scale(x: Double, y: Double)

	fun translate(x: Int, y: Int)

	fun dispose()
}

@Remote("java.awt.image.BufferedImage")
interface AwtImage {
	fun createGraphics(): AwtGraphics
}

@Remote("java.io.File")
interface JavaFile

@Remote("javax.imageio.ImageIO")
interface ImageWriter {
	fun write(image: AwtImage, format: String, file: JavaFile): Boolean
}

@Remote("com.intellij.openapi.editor.ex.EditorEx")
interface EditorComponents {
	fun getContentComponent(): AwtComponent

	fun getGutterComponentEx(): AwtComponent

	fun getInlayModel(): InlayModelRef
}

@Remote("com.intellij.openapi.editor.InlayModel")
interface InlayModelRef {
	fun hasInlineElementsInRange(startOffset: Int, endOffset: Int): Boolean
}

@Remote("com.intellij.openapi.ui.popup.JBPopupFactory")
interface PopupFactory {
	fun getInstance(): PopupFactory

	fun getChildPopups(component: AwtComponent): List<Popup>
}

@Remote("com.intellij.openapi.ui.popup.JBPopup")
interface Popup {
	fun getContent(): AwtComponent

	fun cancel()
}

/** Twice the pixels of the screen, so the text stays sharp on a screen that scales the page. */
private const val SCALE = 2

/**
 * The screenshots of the plugin in the Editors page of the website docs, as PNG in `build/reports/ui/shots`, which `docs/editor-screenshots/intellij.mjs`
 * crops to WebP. The IDE paints each part itself into an image (the editor, a popup), so nothing else on the screen shows and no window needs the focus.
 * `./gradlew testUi --tests "*EditorShots*"`: it opens a copy of the repository, whose first import takes several minutes.
 */
class EditorShots {
	@TempDir
	lateinit var projectDir: Path

	private val repository = Path(System.getProperty("user.dir")).resolve("../..").normalize()

	private val shots = Path(System.getProperty("user.dir"), "build", "reports", "ui", "shots").createDirectories()

	@Test
	fun theTodoExample() {
		val tracked = ProcessBuilder("git", "ls-files", "-z").directory(repository.toFile()).start().inputStream.readAllBytes().decodeToString()
		for (file in tracked.split('\u0000').filter { it.isNotEmpty() }) {
			val source = repository.resolve(file)
			if (source.isRegularFile()) source.copyTo(projectDir.resolve(file).createParentDirectories(), overwrite = true)
		}
		val context = Starter.newContext("lithe-shots", TestCase(IdeInfo.IdeaUltimate, LocalProjectInfo(projectDir)).withVersion(checkNotNull(System.getProperty("ide.test.version"))))
			/** The Kotlin Toolchain plugin imports the modules of the repository: without it `App.lithe` is in no module, and its Kotlin resolves nothing. */
			.apply {
				PluginConfigurator(this).installPluginFromPath(Path(checkNotNull(System.getProperty("path.to.build.plugin"))))
					.installPluginFromPluginManager("org.jetbrains.kotlin-toolchain", ide)
			}
			.also { it.applyVMOptionsPatch { addSystemProperty("idea.trust.all.projects", true) } }
		/** The inferred types of a script show only while the type hints of Kotlin are on, each of its four options, which a new IDE has off. */
		context.paths.configDir.resolve("options/editor.xml").createParentDirectories().writeText(
			"""
			<application>
				<component name="DeclarativeInlayHintsSettings">
					<option name="enabledOptions">
						<map>
							<entry key="kotlin.references.types.hints#hints.type.property" value="true" />
							<entry key="kotlin.references.types.hints#hints.type.variable" value="true" />
							<entry key="kotlin.references.types.hints#hints.type.function.return" value="true" />
							<entry key="kotlin.references.types.hints#hints.type.function.parameter" value="true" />
						</map>
					</option>
					<option name="providerIdToEnabled">
						<map>
							<entry key="kotlin.references.types.hints" value="true" />
						</map>
					</option>
				</component>
			</application>
			""".trimIndent(),
		)
		context.runIdeWithDriver(runTimeout = 45.minutes).useDriverAndCloseIde {
			waitForIndicators(30.minutes)
			val project = singleProject()
			/** By its path on disk: `openFile` looks under the content roots, which are the modules once the toolchain imported them. */
			val app = checkNotNull(utility(LocalFileSystemRef::class).getInstance().refreshAndFindFileByPath(projectDir.resolve("examples/todo/src/App.lithe").toString()))
			withContext(OnDispatcher.EDT) { openEditor(app, project) }
			val editor = checkNotNull(selectedTextEditor(project))
			val text = editor.getDocument().getText()
			val components = cast(editor, EditorComponents::class)
			/**
			 * The inferred types come once the toolchain imported the modules and the server and the component headers answered, and each refresh of the
			 * headers restarts the highlighting, which drops the hints until the next pass: the shot waits for them, then for the work left, and for them again.
			 */
			val hasHints = { withContext(OnDispatcher.EDT) { components.getInlayModel().hasInlineElementsInRange(0, text.length) }.takeIf { it } }
			checkNotNull(poll(5.minutes, hasHints)) { "No inlay hints" }
			waitForIndicators(30.minutes)
			waitForCodeAnalysis(project, editor.getVirtualFile())
			checkNotNull(poll(1.minutes, hasHints)) { "No inlay hints after the last pass" }
			shot(listOf(components.getGutterComponentEx(), components.getContentComponent()), "overview")

			val content = components.getContentComponent()
			for ((name, offset) in listOf("hover-kotlin" to text.indexOf("todos.filter") + "todos.f".length, "hover-component" to text.indexOf("<TodoItem") + 2)) {
				/**
				 * What **Quick Documentation** runs, called directly: its action and the hover of the mouse both wait for an IDE that has the focus, which
				 * the window of a test doesn't keep while someone works on the screen. The popup shows once the targets resolve, which takes longer while
				 * the Kotlin analysis is busy, so the request repeats until it shows.
				 */
				val popup = checkNotNull(poll(2.minutes) {
					withContext(OnDispatcher.EDT) { editor.getCaretModel().moveToOffset(offset) }
					/** The targets of the caret are read from the PSI while the request builds its data, which needs a read action. */
					withReadAction(OnDispatcher.EDT) {
						service(DocumentationManagerRef::class, project).actionPerformed(utility(DataManagerRef::class).getInstance().getDataContext(content), null, null)
					}
					poll(10.seconds) { withContext(OnDispatcher.EDT) { utility(PopupFactory::class).getInstance().getChildPopups(utility(Swing::class).getRoot(content)) }.lastOrNull() }
				}) { "No documentation popup for $name" }
				/** The popup grows while its content loads, so it is shot once that settled. */
				Thread.sleep(1_000)
				shot(listOf(popup.getContent()), name)
				/** An open popup takes the next request for itself instead of showing a new one. */
				withContext(OnDispatcher.EDT) { popup.cancel() }
			}
		}
	}

	/** Runs [attempt] every half second until it gives something, or `null` once [timeout] passed. */
	private fun <T : Any> poll(timeout: Duration, attempt: () -> T?): T? {
		val end = TimeSource.Monotonic.markNow() + timeout
		while (end.hasNotPassedNow()) {
			attempt()?.let { return it }
			Thread.sleep(500)
		}
		return null
	}

	/**
	 * Paints [parts] side by side into a PNG named [name], on the event thread, where Swing paints. The gutter and the content of an editor are as tall as
	 * the whole file, so the image holds every line whatever the size of the window, and the script that makes the WebP crops it.
	 */
	private fun Driver.shot(parts: List<AwtComponent>, name: String) = withContext(OnDispatcher.EDT) {
		val image = new(AwtImage::class, parts.sumOf { it.getWidth() } * SCALE, parts.maxOf { it.getHeight() } * SCALE, BufferedImage.TYPE_INT_ARGB)
		val graphics = image.createGraphics()
		graphics.scale(SCALE.toDouble(), SCALE.toDouble())
		for (part in parts) {
			part.paint(graphics)
			graphics.translate(part.getWidth(), 0)
		}
		graphics.dispose()
		check(utility(ImageWriter::class).write(image, "png", new(JavaFile::class, shots.resolve("$name.png").toString())))
	}
}
