package io.github.ayfri.lithe.gradle

import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.StateDeclarations
import io.github.ayfri.lithe.compiler.compile
import io.github.ayfri.lithe.compiler.componentIndex
import io.github.ayfri.lithe.compiler.stateDeclarations
import io.github.ayfri.lithe.workspace.EditorConfigs
import io.github.ayfri.lithe.compiler.isKobwebPage
import io.github.ayfri.lithe.compiler.kobwebComposable
import io.github.ayfri.lithe.compiler.kobwebPage
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Compiles the `.lithe` files of [sources] to the Kotlin the browser runs, in [kotlin], and their scoped styles to `public/lithe.css` in [resources]. A file
 * under [root] takes its package from its folders. A browser renders the pages of a Compose site, so the Kotlin Lithe writes for static rendering is left out.
 * In a Kobweb site ([kobweb]), a file of the package `<group>.pages` is a page too, and any other component without required props is a composable of the
 * same name, which a Markdown page renders.
 */
@CacheableTask
abstract class CompileLithe : DefaultTask() {
	@get:InputFiles
	@get:PathSensitive(PathSensitivity.RELATIVE)
	abstract val sources: ConfigurableFileCollection

	/** The `.kt` files of the site, whose `by state` properties a binding writes. */
	@get:InputFiles
	@get:PathSensitive(PathSensitivity.RELATIVE)
	abstract val kotlinSources: ConfigurableFileCollection

	@get:Internal
	abstract val root: DirectoryProperty

	/** The group of the project, not `group`, which every task has. */
	@get:Input
	abstract val siteGroup: Property<String>

	@get:Input
	abstract val kobweb: Property<Boolean>

	/** The name of the module, which the classes that scope the styles start from. */
	@get:Input
	abstract val module: Property<String>

	/** The `.editorconfig` files of the project and of the folders above, whose `lithe_suppress` leaves warnings out. */
	@get:InputFiles
	@get:PathSensitive(PathSensitivity.NONE)
	abstract val editorConfigs: ConfigurableFileCollection

	/** What `lithe { suppress(...) }` names, and the file that tells it to the editors. */
	@get:Input
	abstract val suppressed: SetProperty<String>

	@get:OutputFile
	abstract val suppressedFile: RegularFileProperty

	@get:OutputDirectory
	abstract val kotlin: DirectoryProperty

	@get:OutputDirectory
	abstract val resources: DirectoryProperty

	@TaskAction
	fun compile() {
		val root = root.get().asFile
		val written = sources.files.sorted()
		val files = written.map { LitheSource("src/${it.relativeTo(root).invariantSeparatorsPath}", it.readText()) }
		/**
		 * No `const val` names: the stylesheet of a constant holds `${NAME}` for the Kotlin compiler to inline, which a site build reads back from the JVM
		 * output, and this task writes the CSS as it is. A constant is then a value like any other.
		 */
		val options = CompileOptions(
			module = module.get(),
			states = kotlinSources.files.fold(StateDeclarations()) { found, file -> found + stateDeclarations(file.readText()) },
			components = componentIndex(files),
			suppressed = suppressed.get(),
		)
		suppressedFile.get().asFile.writeText(suppressed.get().sorted().joinToString("\n"))
		val editorConfigs = EditorConfigs()
		val results = files.zip(written) { source, file -> source to compile(source, options.suppressing(editorConfigs.suppressed(file.toPath()))) }
		val kobweb = kobweb.get()
		val group = siteGroup.get()
		val misplaced = files.filter { it.page != null && !(kobweb && isKobwebPage(it, group)) }
		for ((_, result) in results) for (diagnostic in result.diagnostics) logger.warn("$diagnostic")
		for (source in misplaced) {
			val where = if (kobweb) "a file of the package `$group.pages`" else "the pages of a Kobweb site"
			val (line, column) = source.position(source.page!!.span.start)
			logger.error("${source.path}:$line:$column: `<page>` belongs to $where")
		}
		if (results.any { it.second.component == null } || misplaced.isNotEmpty()) throw GradleException("The Lithe components have errors.")

		val kotlin = kotlin.get().asFile.also { it.deleteRecursively() }
		val styles = StringBuilder()
		for ((source, result) in results) {
			val component = result.component!!
			val folder = kotlin.resolve(source.packageName.replace('.', '/')).also { it.mkdirs() }
			folder.resolve("${source.componentName}.lithe.kt").writeText(component.js)
			if (kobweb) (kobwebPage(source, group) ?: kobwebComposable(source))?.let { folder.resolve(it.fileName).writeText(it.code) }
			component.css?.let(styles::append)
		}
		resources.get().asFile.resolve("public").also { it.mkdirs() }.resolve("lithe.css").writeText("$styles")
	}
}
