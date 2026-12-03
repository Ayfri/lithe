@file:OptIn(ExperimentalBuildToolsApi::class, ExperimentalCompilerArgument::class, DelicateBuildToolsApi::class)

package io.github.ayfri.lithe.builder

import io.github.ayfri.lithe.workspace.KotlinModule
import org.jetbrains.kotlin.buildtools.api.DelicateBuildToolsApi
import org.jetbrains.kotlin.buildtools.api.ExperimentalBuildToolsApi
import org.jetbrains.kotlin.buildtools.api.arguments.CommonCompilerArguments
import org.jetbrains.kotlin.buildtools.api.arguments.ExperimentalCompilerArgument
import org.jetbrains.kotlin.buildtools.api.arguments.JvmCompilerArguments
import org.jetbrains.kotlin.buildtools.api.jvm.JvmPlatformToolchain
import java.lang.reflect.InvocationTargetException
import java.net.URLClassLoader
import java.nio.file.Path
import kotlin.concurrent.thread
import kotlin.time.Duration

/** Compiles [modules] and their [generated] sources to class folders in the shared cache, and runs them for static rendering. */
class KotlinJvmBuild(
	modules: List<KotlinModule>,
	toolchain: Toolchain,
	mavenCache: Path,
	private val renderTimeout: Duration? = null,
) : KotlinCompile(modules, toolchain, mavenCache) {
	private val jvm = toolchains.getToolchain(JvmPlatformToolchain::class.java)

	/** The sources the build compiles with the ones of each module. */
	var generated = emptyMap<KotlinModule, List<Path>>()

	/** The classes of the libraries, kept between builds so the JVM loads and optimizes them once. */
	private var libraryLoader: URLClassLoader? = null

	/**
	 * Compiles the modules and calls the `main` of [mainClass] with [arguments], or returns false with the errors in the build log. It runs in this JVM
	 * because starting one takes longer than rendering a page. What it prints goes to the output of this process.
	 */
	context(_: StringBuilder)
	fun run(mainClass: String, vararg arguments: String): Boolean {
		val libraries = resolve("jar", "components-resources", "--platform-group=jvm", "--scope=runtime")
		val outputs = ArrayList<Path>()
		val keys = ArrayList<String>()
		for (module in modules) {
			val generatedSources = generated[module].orEmpty()
			val sources = module.sources("jvm") + generatedSources
			/** A module with browser code only has nothing to run here, and the compiler takes an empty list of sources for a REPL. */
			if (sources.isEmpty()) continue
			val key = compileKey("jvm", module, generatedSources, keys, libraries)
			val output = timed("compile jvm ${module.name}") {
				cache.folder("jvm-${module.name}", key) { compile(module, sources, outputs + libraries, it) }
			} ?: return false
			/** `add`, since a `Path` is an `Iterable<Path>` of its segments, which `+=` would add one by one. */
			outputs.add(output)
			keys += key
		}
		timed("render") { call(outputs, libraries, mainClass, arguments) }
		return true
	}

	/**
	 * The classes of the app are loaded anew for each call and the thread ends with it: the runtime keeps a thread local, which would keep the classes of
	 * every build alive on a thread that stays. It is a daemon, so a render that never ends doesn't keep the process alive. Without a [renderTimeout], the
	 * build waits for the render as long as it takes.
	 */
	private fun call(outputs: List<Path>, libraries: List<Path>, mainClass: String, arguments: Array<out String>) {
		fun urls(paths: List<Path>) = paths.map { it.toUri().toURL() }.toTypedArray()
		val parent = libraryLoader?.takeIf { it.urLs.contentEquals(urls(libraries)) }
			?: URLClassLoader(urls(libraries), ClassLoader.getPlatformClassLoader()).also {
				libraryLoader?.close()
				libraryLoader = it
			}
		URLClassLoader(urls(outputs), parent).use { loader ->
			var failure: Throwable? = null
			val render = thread(isDaemon = true, contextClassLoader = loader) {
				failure = runCatching { loader.loadClass(mainClass).getMethod("main", Array<String>::class.java).invoke(null, arguments) }.exceptionOrNull()
			}
			if (renderTimeout == null) render.join() else render.join(renderTimeout.inWholeMilliseconds)
			if (render.isAlive) {
				val stack = render.stackTrace
				/** The interrupt frees a render waiting on an `@await` or a sleep. A busy loop keeps its thread until the server stops: `Thread.stop` is gone. */
				render.interrupt()
				error("Static rendering didn't end within $renderTimeout, it is at:\n" + stack.joinToString("\n") { "\tat $it" })
			}
			failure?.let { error("Static rendering failed:\n${((it as? InvocationTargetException)?.cause ?: it).stackTraceToString()}") }
		}
	}

	override fun close() {
		libraryLoader?.close()
		super.close()
	}

	context(_: StringBuilder)
	private fun compile(module: KotlinModule, sources: List<Path>, classpath: List<Path>, output: Path): Boolean {
		val arguments = jvm.jvmCompilationOperationBuilder(sources, output)
		/** Raw strings first, like in the JS build. The compiler runs on the toolchain's JDK 25, and Compose needs a recent target. */
		arguments.compilerArguments.applyCommandLineArguments(listOf("-jvm-target", "25") + module.multiplatformArguments)
		arguments.compilerArguments[JvmCompilerArguments.MODULE_NAME] = module.name
		arguments.compilerArguments[JvmCompilerArguments.NO_STDLIB] = true
		arguments.compilerArguments[JvmCompilerArguments.NO_REFLECT] = true
		arguments.compilerArguments[JvmCompilerArguments.CLASSPATH] = classpath
		plugins(module)?.let { arguments.compilerArguments[CommonCompilerArguments.COMPILER_PLUGINS] = it }
		return execute(arguments.build())
	}
}
