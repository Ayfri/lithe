@file:OptIn(ExperimentalBuildToolsApi::class, ExperimentalCompilerArgument::class)

package io.github.ayfri.lithe.builder

import io.github.ayfri.lithe.workspace.KotlinModule
import io.github.ayfri.lithe.workspace.contentKey
import org.jetbrains.kotlin.buildtools.api.BuildOperation
import org.jetbrains.kotlin.buildtools.api.CompilationResult
import org.jetbrains.kotlin.buildtools.api.ExperimentalBuildToolsApi
import org.jetbrains.kotlin.buildtools.api.KotlinLogger
import org.jetbrains.kotlin.buildtools.api.KotlinToolchains
import org.jetbrains.kotlin.buildtools.api.arguments.CompilerPlugin
import org.jetbrains.kotlin.buildtools.api.arguments.CompilerPluginOption
import org.jetbrains.kotlin.buildtools.api.arguments.ExperimentalCompilerArgument
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readLines
import kotlin.io.path.writeLines

/**
 * The compiler of one platform, loaded in this JVM through the Kotlin Build Tools API. [modules] come dependencies first, the app last. The toolchain is
 * only asked for the resolved libraries of the app, which [mavenCache] holds.
 */
abstract class KotlinCompile(
	protected val modules: List<KotlinModule>,
	private val toolchain: Toolchain,
	private val mavenCache: Path,
) : AutoCloseable {
	protected val app = modules.last()
	protected val cache = toolchain.cache

	protected val toolchains = KotlinToolchains.loadImplementation(KotlinToolchains::class.java.classLoader)
	private val session = toolchains.createBuildSession()
	private val policy = toolchains.createInProcessExecutionPolicy()

	override fun close() {
		/** A dependency resolution can still run when the dev server stops. */
		toolchain.destroy()
		session.close()
	}

	/**
	 * The libraries of the app with the file [extension], from `show dependencies` with the extra [arguments]. `compose: enabled` makes the toolchain
	 * depend on the Compose resources library, which brings Compose UI, foundation and skiko, and nothing uses them unless a module has a
	 * `composeResources` folder, so [resources] and everything below it is left out.
	 *
	 * Starting the toolchain takes seconds, so the answer is cached until the wrapper, the project file, a module file or a template changes. Each app has
	 * its own folder: in a shared one, which only keeps the latest outputs, apps building side by side delete each other's.
	 */
	context(_: StringBuilder)
	protected fun resolve(extension: String, resources: String, vararg arguments: String): List<Path> = timed("resolve $extension") {
		val excluded = if (modules.any { Files.isDirectory(it.dir.resolve("composeResources")) }) emptySet() else setOf(resources)
		val key = contentKey {
			add(extension, excluded, mavenCache, arguments.toList())
			val projectFiles = PROJECT_FILES.map(toolchain.workDir::resolve).filter(Files::isRegularFile)
			for (file in listOf(toolchain.wrapper) + projectFiles + modules.flatMap { it.settings }) file(file)
		}
		fun read(folder: Path) = folder.resolve(LIBRARY_LIST).readLines().map(Path::of)
		val folder = cache.folder("dependencies-${app.name}", key, valid = { read(it).all(Files::isRegularFile) }) { folder ->
			val tree = toolchain.run("show", "dependencies", "--module=${app.name}", *arguments)
			check(tree.ok) { "Cannot resolve the dependencies of ${app.name}:\n${tree.log}" }
			val libraries = librariesOf(tree.log, mavenCache, extension, excluded)
			check(libraries.isNotEmpty()) { "No $extension of ${app.name} found in $mavenCache, pass --toolchain-cache" }
			folder.resolve(LIBRARY_LIST).writeLines(libraries.map(Path::toString))
			true
		}
		read(folder!!)
	}

	/** The key of one compilation: this builder, the compiler, the module with its sources, and everything it is compiled against. */
	protected fun compileKey(platform: String, module: KotlinModule, generated: List<Path>, upstream: List<String>, libraries: List<Path>) = contentKey {
		add(BUILDER, toolchains.getCompilerVersion(), platform, module.name, upstream, libraries)
		for (file in module.settings) file(file)
		for (source in module.sources(platform)) file(source, module.dir.relativize(source))
		for (source in generated) file(source)
	}

	/** The compiler plugins [module] asks for in its `module.yaml`, or null when it asks for none. */
	protected fun plugins(module: KotlinModule): List<CompilerPlugin>? =
		listOfNotNull(if (module.compose) composePlugin() else null, if (module.serialization) serializationPlugin() else null).takeIf { it.isNotEmpty() }

	private fun pluginJar(name: String, label: String): Path {
		val version = toolchains.getCompilerVersion()
		val jar = mavenCache.resolve("org/jetbrains/kotlin/$name/$version/$name-$version.jar")
		check(Files.isRegularFile(jar)) { "$label compiler plugin not found: $jar. Build ${app.name} once with the toolchain so it downloads the plugin." }
		return jar
	}

	/** The toolchain downloads the plugin with the first compile of a module that uses Compose. */
	private fun composePlugin(): CompilerPlugin {
		val jar = pluginJar("kotlin-compose-compiler-plugin-embeddable", "Compose")
		val options = listOf("generateFunctionKeyMetaAnnotations" to "true", "sourceInformation" to "false")
		return CompilerPlugin("androidx.compose.compiler.plugins.kotlin", listOf(jar), options.map { (key, value) -> CompilerPluginOption(key, value) }, emptySet())
	}

	/** The toolchain downloads the plugin with the first compile of a module that enables the serialization. */
	private fun serializationPlugin() =
		CompilerPlugin("org.jetbrains.kotlinx.serialization", listOf(pluginJar("kotlin-serialization-compiler-plugin-embeddable", "Serialization")), emptyList(), emptySet())

	context(log: StringBuilder)
	protected fun execute(operation: BuildOperation<CompilationResult>) =
		session.executeOperation(operation, policy, Messages(log)) == CompilationResult.COMPILATION_SUCCESS

	/** Collects the errors and warnings of the compiler, which is what the overlay shows. */
	private class Messages(private val log: StringBuilder) : KotlinLogger {
		override val isDebugEnabled = false

		override fun error(msg: String, throwable: Throwable?) {
			log.appendLine(msg)
		}

		override fun warn(msg: String, throwable: Throwable?) {
			log.appendLine("warning: $msg")
		}

		override fun info(msg: String) {}

		override fun debug(msg: String) {}

		override fun lifecycle(msg: String) {}
	}

	private companion object {
		/** Files of the project directory, next to the wrapper, that change what the toolchain resolves. */
		val PROJECT_FILES = listOf("project.yaml", "libs.versions.toml", "gradle/libs.versions.toml")
		const val LIBRARY_LIST = "libraries.txt"

		/** A hash of the code of the builder, so it never reuses what another version of it wrote. */
		val BUILDER: String by lazy {
			val code = Path.of(KotlinCompile::class.java.protectionDomain.codeSource.location.toURI()).toFile()
			contentKey { for (file in code.walk().filter { it.isFile }.sortedBy { it.path }) file(file.toPath()) }
		}
	}
}
