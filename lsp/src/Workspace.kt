package io.github.ayfri.lithe.lsp

import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.compile
import io.github.ayfri.lithe.compiler.editor.Component
import io.github.ayfri.lithe.compiler.editor.Declaration
import io.github.ayfri.lithe.compiler.editor.EditorFile
import io.github.ayfri.lithe.compiler.editor.FileIndex
import io.github.ayfri.lithe.compiler.editor.KotlinFile
import io.github.ayfri.lithe.compiler.editor.Project
import io.github.ayfri.lithe.compiler.editor.SymbolId
import io.github.ayfri.lithe.lsp.features.generatedKotlin
import io.github.ayfri.lithe.compiler.editor.index
import io.github.ayfri.lithe.compiler.editor.scriptDeclarations
import io.github.ayfri.lithe.workspace.EditorConfigs
import io.github.ayfri.lithe.workspace.KotlinModule
import io.github.ayfri.lithe.workspace.LitheModules
import io.github.ayfri.lithe.workspace.isModule
import io.github.ayfri.lithe.workspace.loadModules
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import kotlin.io.path.extension
import kotlin.io.path.name
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.pathString
import kotlin.io.path.readText

/** The folders no module is looked for in: build output, dependencies and what editors and version control keep. */
private val SKIPPED = setOf("build", "out", "node_modules", ".git", ".idea", ".kotlin", ".gradle")
private const val SEARCH_DEPTH = 24

/**
 * A file the editor sees, with the text the editor holds: the [options] it compiles with, what the [project] around it declares, and its [module], null
 * outside one.
 */
class Analyzed(val file: EditorFile, val options: CompileOptions, val project: Project, val module: KotlinModule? = null) {
	val source get() = file.source
	val positions by lazy { Positions(source) }
	val index by lazy { index(file, project) }
	/** Shared by the diagnostics and the fixes, which an editor asks for again each time the caret moves. */
	val compiled by lazy { compile(source, options) }
	/** Every lens of the file looks its declaration up here. */
	val declarations by lazy { scriptDeclarations(index) }
	/** The Kotlin the file compiles to in a Gradle project, which an editor asks about on every hover. */
	val kotlin by lazy { generatedKotlin(this) }
}

/**
 * The modules of the open files and of the folders of the workspace, where the text of an open document replaces the saved one. A file is known by its
 * path, which is the key of its [EditorFile].
 */
class Workspace(private val documents: Documents) {
	/** The folders the editor opened, which hold the modules a search of uses reads. */
	val roots = LinkedHashSet<Path>()

	/** Counts the changes of the files as saved, so the report on the whole workspace knows when it is old. Typing doesn't count. */
	var generation = 0
		private set

	/** Read again once a file of theirs changes, by module folder. */
	private val modules = HashMap<Path, LitheModules>()
	private val projects = HashMap<LitheModules, Project>()
	private val analyzed = HashMap<Path, Analyzed>()
	/** The `.lithe` files of the modules a search found, until files appear or leave. */
	private var found: List<Path>? = null

	/** The text of the files read from disk, until they change. */
	private val onDisk = HashMap<Path, Pair<FileTime, String>>()

	/** Files or modules may have appeared, left or changed on disk: everything is read again. */
	fun changed() {
		generation++
		modules.clear()
		projects.clear()
		analyzed.clear()
		found = null
	}

	/** A file was saved, which the report on the whole workspace covers from now on. */
	fun saved() {
		generation++
	}

	/** The text of the open file [path] changed. Only the modules that read it are read again, so typing stays fast in a large workspace. */
	fun edited(path: Path) {
		val affected = modules.filterValues { module -> path in module.kotlin || module.sources.any { it.file == path } }
		affected.values.forEach(projects::remove)
		modules.keys.removeAll(affected.keys)
		analyzed.keys.removeAll { it == path || moduleOf(it) in affected }
	}

	private fun moduleOf(file: Path) = generateSequence(file.parent) { it.parent }.firstOrNull(::isModule)

	private fun load(module: Path) = modules.getOrPut(module) {
		LitheModules(loadModules(module), documents.paths.filter { it.name.endsWith(".lithe") }, ::read)
	}

	private fun project(modules: LitheModules) = projects.getOrPut(modules) {
		Project(
			modules.sources.map { Component(EditorFile(it.file.pathString, it.source)) },
			modules.kotlin.map { (path, text) -> EditorFile(path.pathString, LitheSource(path.pathString, text)) },
			::kotlinFile,
		)
	}

	/** The `.kt` files parsed so far, by path, kept until their text changes. */
	private val kotlinFiles = HashMap<String, KotlinFile>()

	private fun kotlinFile(file: EditorFile) =
		kotlinFiles[file.key]?.takeIf { it.file.content == file.content } ?: KotlinFile(file).also { kotlinFiles[file.key] = it }

	/** [file] with what its module and the modules it depends on declare, or on its own outside a module. */
	fun analyze(file: Path): Analyzed = analyzed.getOrPut(file) {
		val modules = moduleOf(file)?.let(::load)
		val entry = modules?.sources?.firstOrNull { it.file == file }
		if (modules == null || entry == null) {
			val alone = EditorFile(file.pathString, LitheSource("src/${file.name}", read(file)))
			Analyzed(alone, CompileOptions(suppressed = EditorConfigs().suppressed(file)), Project(listOf(Component(alone))))
		} else {
			val project = project(modules)
			/** The module spells its files its own way: Windows paths match whatever their case, the keys of the project are texts. */
			Analyzed(project.componentOf(entry.file.pathString)!!.file, modules.options(entry), project, entry.module)
		}
	}

	/** The indexes of files as they would be with new [sources], by file key, which a rename checks before it writes them. */
	fun reread(sources: Map<String, LitheSource>): (String) -> FileIndex = { key ->
		val project = analyze(Path.of(key)).project
		val components = project.components.map { component ->
			sources[component.file.key]?.let { Component(EditorFile(component.file.key, it)) } ?: component
		}
		val replaced = Project(components, project.kotlin.map { it.file }, ::kotlinFile)
		index(replaced.componentOf(key)!!.file, replaced)
	}

	private fun search(): List<Path> {
		val files = LinkedHashSet<Path>()
		/** An open file may belong to a module outside of the folders the editor opened. */
		val searched = roots + documents.paths.filter { it.extension == "lithe" }.mapNotNull(::moduleOf)
		for (root in searched.filter(Files::isDirectory)) Files.walkFileTree(root, emptySet(), SEARCH_DEPTH, object : SimpleFileVisitor<Path>() {
			override fun preVisitDirectory(dir: Path, attributes: BasicFileAttributes) =
				if (dir != root && dir.name in SKIPPED) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE

			override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
				if (file.extension == "lithe") files.add(file.normalize())
				return FileVisitResult.CONTINUE
			}
		})
		/** The sources of a module are the files of its `src` folder, or of `src/jsMain/kotlin` in a Gradle project. */
		return files.filter { file -> moduleOf(file)?.let { file.startsWith(KotlinModule(it, emptyList()).litheRoot) } == true }
	}

	/** Every `.lithe` file of the modules under the roots, and of the open documents. */
	fun files(): List<Path> = ((found ?: search().also { found = it }) + documents.paths.filter { it.extension == "lithe" }).distinct()

	/**
	 * The index of every file that can name [declaration]: the ones that write its name, in the modules that see the file declaring it. What a component
	 * declares in its script or markup is only seen there, and a parent that passes a prop names the component too. A callback such as `onValueChange`
	 * writes the name of its prop with another case.
	 */
	fun indexes(declaration: Declaration): Sequence<FileIndex> {
		val declaring = declaration.file.key
		if (declaration.id is SymbolId.Declared && declaring.endsWith(".lithe")) return sequenceOf(analyze(Path.of(declaring)).index)
		val component = (declaration.id as? SymbolId.OfProp)?.let { Path.of(it.file).nameWithoutExtension }
		return files().asSequence()
			.filter { file ->
				if (file.pathString == declaring) return@filter true
				val text = read(file)
				text.contains(declaration.text, ignoreCase = true) && (component == null || component in text)
			}
			.map(::analyze)
			.filter { it.file.key == declaring || it.project.componentOf(declaring) != null || it.project.kotlin.any { file -> file.file.key == declaring } }
			.map { it.index }
	}

	fun read(file: Path): String {
		documents[file]?.let { return it.text }
		val modified = Files.getLastModifiedTime(file)
		onDisk[file]?.takeIf { it.first == modified }?.let { return it.second }
		return file.readText().also { onDisk[file] = modified to it }
	}
}
