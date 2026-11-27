package io.github.ayfri.lithe.lsp

import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.editor.Component
import io.github.ayfri.lithe.compiler.editor.EditorFile
import io.github.ayfri.lithe.compiler.editor.Project
import io.github.ayfri.lithe.compiler.editor.index
import io.github.ayfri.lithe.workspace.LitheModules
import io.github.ayfri.lithe.workspace.loadModules
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.pathString
import kotlin.io.path.readText

/** A file the editor sees, with the text the editor holds: the [options] it compiles with and what the [project] around it declares. */
class Analyzed(val file: EditorFile, val options: CompileOptions, val project: Project) {
	val source get() = file.source
	val index by lazy { index(file, project) }
}

/** The projects of the open files, where the text of an [open] file replaces the saved one. A file is known by its path. */
class Workspace(private val open: Map<Path, String>) {
	/** Read again after any change, by module folder. */
	private val modules = HashMap<Path, LitheModules>()
	private val projects = HashMap<LitheModules, Project>()

	fun changed() {
		modules.clear()
		projects.clear()
	}

	/** [file] with what its module and the modules it depends on declare, or on its own outside a module. */
	fun analyze(file: Path): Analyzed {
		val module = generateSequence(file.parent) { it.parent }.firstOrNull { it.resolve("module.yaml").exists() }?.let(::load)
		val entry = module?.sources?.firstOrNull { it.file == file }
		if (module == null || entry == null) {
			val alone = EditorFile(file.pathString, LitheSource("src/${file.name}", read(file)))
			return Analyzed(alone, CompileOptions(), Project(listOf(Component(alone))))
		}
		val project = projects.getOrPut(module) {
			Project(
				module.sources.map { Component(EditorFile(it.file.pathString, it.source)) },
				module.kotlin.map { (path, text) -> EditorFile(path.pathString, LitheSource(path.pathString, text)) },
			)
		}
		/** The module spells its files its own way: Windows paths match whatever their case, the keys of the project are texts. */
		return Analyzed(project.componentOf(entry.file.pathString)!!.file, module.options(entry.module), project)
	}

	private fun load(module: Path) = modules.getOrPut(module) { LitheModules(loadModules(module), open.keys.filter { it.name.endsWith(".lithe") }, ::read) }

	private fun read(file: Path) = open[file] ?: file.readText()
}
