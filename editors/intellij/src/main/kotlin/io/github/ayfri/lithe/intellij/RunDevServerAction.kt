package io.github.ayfri.lithe.intellij

import com.intellij.execution.RunContentExecutor
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import java.util.concurrent.ConcurrentHashMap
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.filters.RegexpFilter
import com.intellij.execution.filters.UrlFilter
import com.intellij.execution.process.KillableProcessHandler
import com.intellij.execution.process.ProcessHandler
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.readText

/**
 * What it takes to serve [module], a folder with a `module.yaml`, with the dev server of the Kotlin toolchain project at [root]. That server is a module of the
 * toolchain project (`./kotlin run -m devserver -- --module <dir>`), so it runs where `project.yaml` lists it, which is the repository of Lithe: the sites of other
 * build tools have their own, such as `kobweb run`.
 */
internal class DevServerCommand(val root: Path, val module: Path) {
	fun commandLine() = GeneralCommandLine(
		root.resolve(if (SystemInfo.isWindows) "kotlin.bat" else "kotlin").toString(),
		"run", "-m", "devserver", "--", "--module", root.relativize(module).invariantSeparatorsPathString, "--project", root.toString(),
	).withWorkDirectory(root.toFile())
}

private val DEVSERVER_MODULE = Regex("^\\s*-\\s*devserver\\s*$", RegexOption.MULTILINE)

/** The command that serves the module of [file], or null for a file outside a module, or in a project whose toolchain has no dev server. */
internal fun devServerCommand(file: Path): DevServerCommand? {
	val module = generateSequence(if (file.isDirectory()) file else file.parent) { it.parent }.firstOrNull { it.resolve("module.yaml").exists() } ?: return null
	val wrapper = if (SystemInfo.isWindows) "kotlin.bat" else "kotlin"
	val root = generateSequence(module.parent) { it.parent }
		.firstOrNull { it.resolve(wrapper).exists() && it.resolve("project.yaml").exists() && DEVSERVER_MODULE.containsMatchIn(it.resolve("project.yaml").readText()) }
		?: return null
	return DevServerCommand(root, module)
}

/**
 * The servers that run, by module, so running a module again stops the one that serves it. They stop with the project and with the plugin, which a dynamic
 * unload needs, since a server left running would keep the class loader of the plugin alive and the port taken.
 */
@Service(Service.Level.PROJECT)
internal class DevServers : Disposable {
	private val running = ConcurrentHashMap<Path, ProcessHandler>()

	fun start(module: Path, handler: ProcessHandler) {
		running.put(module, handler)?.destroyProcess()
		handler.addProcessListener(object : ProcessListener {
			override fun processTerminated(event: ProcessEvent) {
				running.remove(module, handler)
			}
		})
	}

	override fun dispose() {
		running.values.forEach(ProcessHandler::destroyProcess)
		running.clear()
	}
}

/** **Tools | Run Lithe Dev Server**: serves the module of the open file in the Run window, where the address and the files of the errors are links. */
internal class RunDevServerAction : AnAction("Run Lithe Dev Server", "Serve the module of the open file and rebuild it on every save", LitheFileType.icon), DumbAware {
	override fun getActionUpdateThread() = ActionUpdateThread.BGT

	private fun command(event: AnActionEvent) = event.getData(CommonDataKeys.VIRTUAL_FILE)?.takeIf { it.isInLocalFileSystem }?.toNioPath()?.let(::devServerCommand)

	override fun update(event: AnActionEvent) {
		/** The server runs the `kotlin` wrapper of the project, which is code of the project, so a project the user hasn't trusted can't start it. */
		event.presentation.isEnabledAndVisible = event.project?.let(TrustedProjects::isProjectTrusted) == true && command(event) != null
	}

	override fun actionPerformed(event: AnActionEvent) {
		val project = event.project ?: return
		start(project, command(event) ?: return)
	}
}

private fun start(project: Project, command: DevServerCommand) {
	val handler = KillableProcessHandler(command.commandLine())
	project.service<DevServers>().start(command.module, handler)
	RunContentExecutor(project, handler)
		.withTitle("Lithe Dev Server: ${command.module.fileName}")
		.withFilter(UrlFilter())
		/** The errors of the build read `file:line:column: message`. */
		.withFilter(RegexpFilter(project, "\$FILE_PATH\$:\$LINE\$:\$COLUMN\$"))
		.withRerun { start(project, command) }
		.run()
}
