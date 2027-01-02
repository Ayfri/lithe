package io.github.ayfri.lithe.gradle

import io.github.ayfri.lithe.compiler.BrowserNeeds
import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.StateDeclarations
import io.github.ayfri.lithe.compiler.compile
import io.github.ayfri.lithe.compiler.componentIndex
import io.github.ayfri.lithe.compiler.islandCall
import io.github.ayfri.lithe.compiler.kotlinNames
import io.github.ayfri.lithe.compiler.qualifiedCode
import io.github.ayfri.lithe.compiler.renderedComponents
import io.github.ayfri.lithe.compiler.stateDeclarations
import io.github.ayfri.lithe.workspace.EditorConfigs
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
import java.io.File

/**
 * Compiles the `.lithe` files of [sources] for a project that renders its pages on a server, a Ktor one for instance: the Kotlin of the JVM to [jvm] and
 * the one of the browser to [js]. Every component that needs the browser can be an island of a page, since the server renders any of them on any route:
 * with [entry], [jvm] gets the class `LitheComponents`, which lists them with the stylesheet of the components the code of the server names, directly or
 * through others, and which a server finds through the service file of [jvmResources], and [js] the `main` that hydrates them. A file under one of the
 * [roots] takes its package from its folders.
 */
@CacheableTask
abstract class CompileLitheServer : DefaultTask() {
	@get:InputFiles
	@get:PathSensitive(PathSensitivity.RELATIVE)
	abstract val sources: ConfigurableFileCollection

	/** The `.kt` files of the project, whose `by state` properties a binding writes and the browser follows. */
	@get:InputFiles
	@get:PathSensitive(PathSensitivity.RELATIVE)
	abstract val kotlinSources: ConfigurableFileCollection

	/** The `.kt` files the JVM compiles, whose `const val` names a style block writes for the Kotlin compiler to inline. */
	@get:InputFiles
	@get:PathSensitive(PathSensitivity.RELATIVE)
	abstract val jvmKotlinSources: ConfigurableFileCollection

	/** The source folders of [sources], whose paths under them give the packages of the components. */
	@get:Internal
	abstract val roots: ConfigurableFileCollection

	/** The name of the module, which the classes that scope the styles start from. */
	@get:Input
	abstract val module: Property<String>

	/**
	 * Whether the project is a server, which gets the entry points of the components, or a library of components, which doesn't: the same root
	 * `LitheComponents` and `main` in a library and in the server that uses it would clash.
	 */
	@get:Input
	abstract val entry: Property<Boolean>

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
	abstract val jvm: DirectoryProperty

	@get:OutputDirectory
	abstract val jvmResources: DirectoryProperty

	@get:OutputDirectory
	abstract val js: DirectoryProperty

	@TaskAction
	fun compile() {
		val roots = roots.files
		val written = sources.files.sorted()
		val files = written.map { file ->
			LitheSource("src/${file.relativeTo(roots.first { file.startsWith(it) }).invariantSeparatorsPath}", file.readText())
		}
		val options = CompileOptions(
			constants = jvmKotlinSources.files.flatMapTo(HashSet()) { file -> CONSTANT.findAll(file.readText()).map { it.groupValues[1] } },
			module = module.get(),
			states = kotlinSources.files.fold(StateDeclarations()) { found, file -> found + stateDeclarations(file.readText()) },
			components = componentIndex(files),
			perRequest = true,
			suppressed = suppressed.get(),
		)
		suppressedFile.get().asFile.writeText(suppressed.get().sorted().joinToString("\n"))
		val editorConfigs = EditorConfigs()
		val results = files.zip(written).parallelStream()
			.map { (source, file) -> source to compile(source, options.suppressing(editorConfigs.suppressed(file.toPath()))) }.toList()
		for ((_, result) in results) for (diagnostic in result.diagnostics) logger.warn("$diagnostic")
		val pages = files.filter { it.page != null }
		for (source in pages) {
			val (line, column) = source.position(source.page!!.span.start)
			logger.error("${source.path}:$line:$column: `<page>` belongs to the pages of a Kobweb site, a server owns its routes")
		}
		if (results.any { it.second.component == null } || pages.isNotEmpty()) throw GradleException("The Lithe components have errors.")
		val components = results.map { (source, result) -> source to result.component!! }

		val jvm = jvm.get().asFile.also { it.deleteRecursively() }
		val js = js.get().asFile.also { it.deleteRecursively() }
		fun write(folder: File, source: LitheSource, kind: String, code: String) =
			folder.resolve(source.packageName.replace('.', '/')).also { it.mkdirs() }.resolve("${source.componentName}.$kind.kt").writeText(code)
		for ((source, component) in components) {
			/** Not `<Name>.kt`, whose JVM class would clash with a Kotlin file of the same name next to the component. */
			write(jvm, source, "lithe", component.jvm)
			write(js, source, "lithe", component.js)
		}
		val needs = BrowserNeeds(components.groupBy({ it.first.qualifiedName }, { it.second.client }))
		val islands = components.filter { (source) -> needs.browser(source.qualifiedName) }
		for ((source, component) in islands) {
			write(jvm, source, "island", component.island!!.jvm)
			write(js, source, "island", component.island!!.js)
		}

		val resources = jvmResources.get().asFile.also { it.deleteRecursively() }
		if (!entry.get()) return
		/** What the routes can render: the components the server code names, and what those render. */
		val shown = renderedComponents(
			components.groupBy({ it.first.qualifiedName }, { it.second.client }), null,
			jvmKotlinSources.files.flatMapTo(HashSet()) { kotlinNames(it.readText()) },
		)
		val styles = components.filter { it.first.qualifiedName in shown }.sortedBy { it.first.id }.mapNotNull { (source, component) ->
			component.stylesheet?.let { qualifiedCode(source, it) }
		}
		jvm.resolve("LitheComponents.kt").writeText(
			"""
				|import io.github.ayfri.lithe.IslandProps
				|import io.github.ayfri.lithe.SiteComponents
				|
				|class LitheComponents : SiteComponents {
				|	override val islands: Map<String, (IslandProps) -> Unit> = mapOf(${islands.joinToString(",") { (source) ->
					"\n|\t\t\"${source.qualifiedName}\" to { props: IslandProps -> ${islandCall(source)}(props) }"
				}}
				|	)
				|	override val stylesheet = listOf<String>(${styles.joinToString()}).joinToString("")
				|}
				|
			""".trimMargin(),
		)
		resources.resolve("META-INF/services").also { it.mkdirs() }
			.resolve("io.github.ayfri.lithe.SiteComponents").writeText("LitheComponents\n")
		js.resolve("LitheClient.kt").writeText(
			if (islands.isEmpty()) "fun main() {}\n"
			else """
				|import io.github.ayfri.lithe.hydrateServerIslands
				|
				|fun main() {
				|	hydrateServerIslands {${islands.joinToString("") { (source) -> "\n|\t\tisland(\"${source.qualifiedName}\") { props -> ${islandCall(source)}(props) }" }}
				|	}
				|}
				|
			""".trimMargin(),
		)
	}

	private companion object {
		val CONSTANT = Regex("\\bconst\\s+val\\s+([A-Za-z_]\\w*)")
	}
}
