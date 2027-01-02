package io.github.ayfri.lithe.workspace

import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.StateDeclarations
import io.github.ayfri.lithe.compiler.componentIndex
import io.github.ayfri.lithe.compiler.kotlinNames
import io.github.ayfri.lithe.compiler.stateDeclarations
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.readAttributes
import kotlin.io.path.readText
import kotlin.io.path.relativeTo

/** A `.lithe` [file] of a [module], as the compiler reads it. */
class ModuleSource(val module: KotlinModule, val file: Path, val source: LitheSource)

/**
 * The files of [modules] and the options each component compiles with, which see the constants, states and component props every file declares.
 * Site builds and the language server both make it, so they report the same diagnostics. [read] gives the text of a file, and [unsaved] are `.lithe`
 * files that exist in an editor only. [files] keeps what was read for the next one, which then reads only the files that changed on the disk.
 */
class LitheModules(
	val modules: List<KotlinModule>,
	unsaved: Collection<Path> = emptyList(),
	read: (Path) -> String = { it.readText() },
	files: ModuleFiles? = null,
) {
	private val kotlinFiles = modules.flatMap { it.sources("jvm") + it.sources("js") }.distinct().associateWith { file ->
		files?.kotlin(file, read) ?: KotlinText(read(file))
	}

	/** The text of every Kotlin file, by path. */
	val kotlin: Map<Path, String> = kotlinFiles.mapValues { it.value.text }

	val sources: List<ModuleSource> = modules.flatMap { module ->
		val src = module.litheRoot
		val saved = filesUnder(src).filter { it.extension == "lithe" }
		(saved + unsaved.filter { it.startsWith(src) && it !in saved }).sorted().map { file ->
			val path = "src/${file.relativeTo(src).invariantSeparatorsPathString}"
			ModuleSource(module, file, files?.lithe(file, path, read) ?: LitheSource(path, read(file)))
		}
	}

	init {
		files?.retain(kotlinFiles.keys + sources.map { it.file })
	}

	private val constants = modules.flatMap { it.sources("jvm") }.flatMap { kotlinFiles.getValue(it).constants }.toSet()
	private val states = kotlinFiles.values.fold(StateDeclarations()) { found, file -> found + file.states }

	/** A parent in one module may give attributes to the rest prop of a component in another one. */
	val components = componentIndex(sources.map { it.source })

	/**
	 * Every name the code of the `.kt` files writes, of which a site build keeps the styles of the components a function may render. Only the modules that
	 * see a component count: the runtime, which can't call one, writes names like `Row` or `Link`.
	 */
	val kotlinNames: Set<String> by lazy {
		val components = sources.mapTo(HashSet()) { it.module }
		fun seesComponents(module: KotlinModule): Boolean = module in components || module.dependencies.any(::seesComponents)
		modules.filter(::seesComponents).flatMap { it.sources("jvm") + it.sources("js") }.distinct().flatMapTo(HashSet()) { kotlinFiles.getValue(it).names }
	}

	private val editorConfigs = EditorConfigs()

	fun options(source: ModuleSource, comments: Boolean = true, sourceMaps: Boolean = false, devLiterals: Boolean = false) =
		CompileOptions(constants, source.module.name, states, comments, sourceMaps, components, devLiterals, suppressed = source.module.suppressed + editorConfigs.suppressed(source.file))
}

/**
 * A `.kt` file with the names of its `const val`s, which style blocks inline, the states it declares, which bindings write, and the [names] it writes.
 */
internal class KotlinText(val text: String) {
	val constants = CONSTANT.findAll(text).map { it.groupValues[1] }.toList()
	val states = stateDeclarations(text)
	val names: Set<String> by lazy { kotlinNames(text) }

	private companion object {
		val CONSTANT = Regex("\\bconst\\s+val\\s+([A-Za-z_]\\w*)")
	}
}

/**
 * What [LitheModules] read of each file, with the modification time and size the file had, so the next one scans only the `.kt` files that changed and
 * keeps the [LitheSource] of the others, whose markup is then parsed once. A site build keeps one from build to build, the dev server's included.
 */
class ModuleFiles {
	private class Entry<T>(val modified: FileTime, val size: Long, val value: T)

	private val kotlin = HashMap<Path, Entry<KotlinText>>()
	private val lithe = HashMap<Path, Entry<LitheSource>>()

	internal fun kotlin(file: Path, read: (Path) -> String) = cached(kotlin, file) { KotlinText(read(file)) }

	internal fun lithe(file: Path, path: String, read: (Path) -> String) = cached(lithe, file) { LitheSource(path, read(file)) }

	/** Forgets the files that are gone. */
	internal fun retain(files: Set<Path>) {
		kotlin.keys.retainAll(files)
		lithe.keys.retainAll(files)
	}

	/** The attributes are read before the text, so a save in between leaves an entry that the next build reads again. */
	private fun <T> cached(entries: HashMap<Path, Entry<T>>, file: Path, create: () -> T): T {
		val attributes = file.readAttributes<BasicFileAttributes>()
		val entry = entries[file]?.takeIf { it.modified == attributes.lastModifiedTime() && it.size == attributes.size() }
			?: Entry(attributes.lastModifiedTime(), attributes.size(), create()).also { entries[file] = it }
		return entry.value
	}
}
