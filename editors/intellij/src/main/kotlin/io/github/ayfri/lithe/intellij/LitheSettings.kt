package io.github.ayfri.lithe.intellij

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.BoundSearchableConfigurable
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.DialogPanel
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import java.nio.file.Path
import kotlin.io.path.Path

/** What the user can change about the server, which the settings `lithe.javaHome` and `lithe.server.jar` of the VS Code extension say too. */
@Service(Service.Level.APP)
@State(name = "LitheSettings", storages = [Storage("lithe.xml")])
internal class LitheSettings : SimplePersistentStateComponent<LitheSettings.Values>(Values()) {
	class Values : BaseState() {
		/** The JDK 17 or newer that runs the server, empty for the runtime of the IDE. */
		var javaHome by string("")

		/** Another jar than the one in the plugin, empty for the one in the plugin. */
		var serverJar by string("")
	}

	/** The `java` of the JDK of the settings, or the one of the runtime of the IDE, which is newer than the 17 the server asks. */
	fun java(): Path = state.javaHome.orEmpty().takeIf { it.isNotBlank() }?.let { Path(it, "bin", javaFile()) } ?: ideJava()

	fun serverJar(): Path = state.serverJar.orEmpty().takeIf { it.isNotBlank() }?.let(::Path) ?: pluginPath.resolve("server/lithe-lsp.jar")

	companion object {
		fun getInstance(): LitheSettings = ApplicationManager.getApplication().getService(LitheSettings::class.java)
	}
}

/** **Settings | Languages & Frameworks | Lithe**, which the language server item of the status bar links to. The server starts again when a value changes. */
internal class LitheConfigurable : BoundSearchableConfigurable("Lithe", "io.github.ayfri.lithe.settings") {
	override fun createPanel(): DialogPanel {
		val values = LitheSettings.getInstance().state
		return panel {
			row("JDK of the server:") {
				textFieldWithBrowseButton(FileChooserDescriptorFactory.createSingleFolderDescriptor().withTitle("JDK of the Lithe Server"))
					.bindText({ values.javaHome.orEmpty() }, { values.javaHome = it })
					.comment("A JDK 17 or newer. Empty runs the server with the runtime of the IDE.")
					.align(AlignX.FILL)
			}
			row("Server jar:") {
				textFieldWithBrowseButton(FileChooserDescriptorFactory.createSingleFileDescriptor("jar").withTitle("Lithe Language Server Jar"))
					.bindText({ values.serverJar.orEmpty() }, { values.serverJar = it })
					.comment("Another language server than the one in the plugin. Empty uses the one in the plugin.")
					.align(AlignX.FILL)
			}
		}
	}

	override fun apply() {
		super.apply()
		for (project in ProjectManager.getInstance().openProjects) LspClientManager.getInstance(project).stopAndRestartClientsIfNeeded(LitheLspIntegrationProvider::class.java)
	}
}
