package io.github.ayfri.lithe.workspace

import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.StateDeclarations
import io.github.ayfri.lithe.compiler.componentIndex
import io.github.ayfri.lithe.compiler.stateDeclarations
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.readText
import kotlin.io.path.relativeTo

/** A `.lithe` [file] of a [module], as the compiler reads it. */
class ModuleSource(val module: KotlinModule, val file: Path, val source: LitheSource)

/**
 * The files of [modules] and the options each module compiles its components with, which see the constants, states and component props every file declares.
 * Site builds and the language server both make it, so they report the same diagnostics. [read] gives the text of a file, and [unsaved] are `.lithe`
 * files that exist in an editor only.
 */
class LitheModules(val modules: List<KotlinModule>, unsaved: Collection<Path> = emptyList(), read: (Path) -> String = { it.readText() }) {
	/** The text of every Kotlin file, by path. */
	val kotlin: Map<Path, String> = modules.flatMap { it.sources("jvm") + it.sources("js") }.distinct().associateWith(read)

	val sources: List<ModuleSource> = modules.flatMap { module ->
		val src = module.dir.resolve("src")
		val saved = if (!Files.isDirectory(src)) emptyList() else Files.walk(src).use { files -> files.filter { it.extension == "lithe" }.toList() }
		(saved + unsaved.filter { it.startsWith(src) && it !in saved }).sorted().map { file ->
			ModuleSource(module, file, LitheSource("src/${file.relativeTo(src).invariantSeparatorsPathString}", read(file)))
		}
	}

	private val constants = modules.flatMap { it.sources("jvm") }.flatMap { file -> CONSTANT.findAll(kotlin.getValue(file)).map { it.groupValues[1] } }.toSet()
	private val states = kotlin.values.fold(StateDeclarations()) { found, code -> found + stateDeclarations(code) }

	/** A parent in one module may give attributes to the rest prop of a component in another one. */
	val components = componentIndex(sources.map { it.source })

	fun options(module: KotlinModule, comments: Boolean = true, sourceMaps: Boolean = false) =
		CompileOptions(constants, module.name, states, comments, sourceMaps, components)

	private companion object {
		val CONSTANT = Regex("\\bconst\\s+val\\s+([A-Za-z_]\\w*)")
	}
}
