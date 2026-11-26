@file:OptIn(ExperimentalBuildToolsApi::class, ExperimentalCompilerArgument::class)

package io.github.ayfri.lithe.builder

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

	protected val toolchains = KotlinToolchains.loadImplementation(KotlinToolchains::class.java.classLoader)
	private val session = toolchains.createBuildSession()
	private val policy = toolchains.createInProcessExecutionPolicy()

	override fun close() = session.close()

	/**
	 * The libraries of the app with the file [extension], from `show dependencies` with the extra [arguments]. `compose: enabled` makes the toolchain
	 * depend on the Compose resources library, which brings Compose UI, foundation and skiko, and nothing uses them unless a module has a
	 * `composeResources` folder, so [resources] and everything below it is left out.
	 */
	context(_: StringBuilder)
	protected fun resolve(extension: String, resources: String, vararg arguments: String): List<Path> {
		val tree = timed("resolve $extension") { toolchain.run("show", "dependencies", "--module=${app.name}", *arguments) }
		check(tree.ok) { "Cannot resolve the dependencies of ${app.name}:\n${tree.log}" }
		val excluded = if (modules.any { Files.isDirectory(it.dir.resolve("composeResources")) }) emptySet() else setOf(resources)
		val libraries = librariesOf(tree.log, mavenCache, extension, excluded)
		check(libraries.isNotEmpty()) { "No $extension of ${app.name} found in $mavenCache, pass --toolchain-cache" }
		return libraries
	}

	/** The toolchain downloads the plugin with the first compile of a module that uses Compose. */
	protected fun composePlugin(): CompilerPlugin {
		val version = toolchains.getCompilerVersion()
		val jar = mavenCache.resolve("org/jetbrains/kotlin/kotlin-compose-compiler-plugin-embeddable/$version/kotlin-compose-compiler-plugin-embeddable-$version.jar")
		check(Files.isRegularFile(jar)) { "Compose compiler plugin not found: $jar. Build ${app.name} once with the toolchain so it downloads the plugin." }
		val options = listOf("generateFunctionKeyMetaAnnotations" to "true", "sourceInformation" to "false")
		return CompilerPlugin("androidx.compose.compiler.plugins.kotlin", listOf(jar), options.map { (key, value) -> CompilerPluginOption(key, value) }, emptySet())
	}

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
			log.appendLine(msg)
		}

		override fun info(msg: String) {}

		override fun debug(msg: String) {}

		override fun lifecycle(msg: String) {}
	}
}
