package io.github.ayfri.lithe.intellij

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspIntegrationProvider
import com.intellij.platform.lsp.api.lsWidget.LspClientWidgetItem
import com.intellij.platform.lsp.api.ProjectWideLspClientDescriptor
import java.net.URI
import java.nio.file.Path
import kotlin.io.path.Path

private const val EXTENSION = "lithe"

/**
 * The folder the plugin is installed in, where `build.gradle.kts` puts the server and the grammar: the parent of `lib/`, which holds the jar of the icon of
 * the plugin. The plugin manager gives it too, but only through an internal API, which the Marketplace refuses, and the class loader of a plugin gives its
 * classes no code source to ask.
 */
internal val pluginPath: Path = Path.of(URI(LitheLspIntegrationProvider::class.java.classLoader.getResource("META-INF/pluginIcon.svg")!!.path.substringBefore("!/"))).parent.parent

/** Starts the language server of `.lithe` files for the project of the first one that opens. */
internal class LitheLspIntegrationProvider : LspIntegrationProvider {
	override fun fileOpened(project: Project, file: VirtualFile, clientStarter: LspIntegrationProvider.LspClientStarter) {
		if (file.extension == EXTENSION) clientStarter.ensureClientStarted(LitheLspClientDescriptor(project))
	}

	/** The item of the status bar links to the settings of the plugin. */
	override fun createWidgetItem(lspClient: LspClient, currentFile: VirtualFile?) = LspClientWidgetItem(lspClient, currentFile, LitheFileType.icon, LitheConfigurable::class.java)
}

internal class LitheLspClientDescriptor(project: Project) : ProjectWideLspClientDescriptor(project, "Lithe") {
	override fun isSupportedFile(file: VirtualFile) = file.extension == EXTENSION

	override fun getLanguageId(file: VirtualFile) = EXTENSION

	/**
	 * The server is a jar of Java 17 or newer, run by the runtime of the IDE unless the settings name a JDK: the runtime is always newer, so no JDK has to be
	 * found. `ideHome` tells where the documentation of HTML, CSS and the Kotlin library is, which the server reads from the installation of the IDE.
	 */
	override fun createCommandLine(): GeneralCommandLine {
		val settings = LitheSettings.getInstance()
		return GeneralCommandLine(settings.java().toString(), "-jar", settings.serverJar().toString(), "--stdio")
	}

	/**
	 * `componentTokens`: the server gives a component in a tag its own token type, [LitheColors.COMPONENT], instead of the one of a function.
	 * `markupLanguage`: the server writes its markup code blocks as `lithe`, which the hover of the plugin colors with the grammar of `.lithe` files (see
	 * [highlightedLithe]). Without the Kotlin plugin, the hover of the protocol shows them, which only knows `html`.
	 */
	override fun createInitializationOptions() = buildMap {
		put("ideHome", PathManager.getHomePath())
		put("componentTokens", true)
		if (hasKotlinPlugin()) put("markupLanguage", "lithe")
	}

	/** The component whose lens of generated Kotlin was clicked last, set by [LitheCustomization]. */
	@Volatile
	var generatedFrom: VirtualFile? = null

	/**
	 * The server writes the generated Kotlin a lens opens to the temporary folder, outside every module, where the Kotlin plugin only colors it by its lexer.
	 * It opens instead as a copy in memory analyzed in the module of the component, see [generatedKotlin].
	 */
	override fun findFileByUri(fileUri: String): VirtualFile? {
		val file = super.findFileByUri(fileUri) ?: return null
		val component = generatedFrom
		if (component == null || file.extension != "kt" || "/lithe/generated/" !in file.path || !hasKotlinPlugin()) return file
		return generatedKotlin(project, file, component)
	}

	/** The interface that names `lithe/kotlinMap`, see [kotlinSnapshot]. */
	override val lsp4jServerClass get() = LitheServer::class.java

	override val lspCustomization = LitheCustomization()
}

internal fun javaFile() = if (SystemInfo.isWindows) "java.exe" else "java"

/** The `java` of the runtime of the IDE. */
internal fun ideJava(): Path = Path(System.getProperty("java.home"), "bin", javaFile())
