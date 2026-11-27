package io.github.ayfri.lithe.lsp

import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.editor.Component
import io.github.ayfri.lithe.workspace.LitheModules
import io.github.ayfri.lithe.workspace.loadModules
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.readText

/** A file the editor sees: its [source] with the text the editor holds, the [options] it compiles with and the [components] it can name. */
class Analyzed(val source: LitheSource, val options: CompileOptions, val components: List<Component>, private val files: Map<LitheSource, Path>) {
	/** The file of the source of a component. */
	fun file(source: LitheSource) = files[source]
}

/** The projects of the open files, where the text of an [open] file replaces the saved one. */
class Workspace(private val open: Map<Path, String>) {
	/** Read again after any change, by module folder. */
	private val modules = HashMap<Path, LitheModules>()
	private val components = HashMap<LitheModules, List<Component>>()

	fun changed() {
		modules.clear()
		components.clear()
	}

	/** [file] with what its module and the modules it depends on declare, or on its own outside a module. */
	fun analyze(file: Path): Analyzed {
		val project = generateSequence(file.parent) { it.parent }.firstOrNull { it.resolve("module.yaml").exists() }?.let(::load)
		val entry = project?.sources?.firstOrNull { it.file == file }
		if (project == null || entry == null) {
			val source = LitheSource("src/${file.name}", read(file))
			return Analyzed(source, CompileOptions(), emptyList(), emptyMap())
		}
		val found = components.getOrPut(project) { project.sources.map { Component(it.source) } }
		return Analyzed(entry.source, project.options(entry.module), found, project.sources.associate { it.source to it.file })
	}

	private fun load(module: Path) = modules.getOrPut(module) { LitheModules(loadModules(module), open.keys.filter { it.name.endsWith(".lithe") }, ::read) }

	private fun read(file: Path) = open[file] ?: file.readText()
}
