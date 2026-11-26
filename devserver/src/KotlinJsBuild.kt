@file:OptIn(ExperimentalBuildToolsApi::class, ExperimentalCompilerArgument::class)

package io.github.ayfri.lithe.devserver

import org.jetbrains.kotlin.buildtools.api.BuildOperation
import org.jetbrains.kotlin.buildtools.api.CompilationResult
import org.jetbrains.kotlin.buildtools.api.ExperimentalBuildToolsApi
import org.jetbrains.kotlin.buildtools.api.KotlinLogger
import org.jetbrains.kotlin.buildtools.api.KotlinToolchains
import org.jetbrains.kotlin.buildtools.api.arguments.CommonCompilerArguments
import org.jetbrains.kotlin.buildtools.api.arguments.CommonJsAndWasmArguments
import org.jetbrains.kotlin.buildtools.api.arguments.CommonJsAndWasmCompilerLinkingArguments
import org.jetbrains.kotlin.buildtools.api.arguments.CompilerPlugin
import org.jetbrains.kotlin.buildtools.api.arguments.CompilerPluginOption
import org.jetbrains.kotlin.buildtools.api.arguments.ExperimentalCompilerArgument
import org.jetbrains.kotlin.buildtools.api.arguments.JsCompilerLinkingArguments
import org.jetbrains.kotlin.buildtools.api.arguments.enums.JsEcmaVersion
import org.jetbrains.kotlin.buildtools.api.arguments.enums.JsMainCallMode
import org.jetbrains.kotlin.buildtools.api.arguments.enums.JsModuleKind
import org.jetbrains.kotlin.buildtools.api.js.JsPlatformToolchain
import java.nio.file.Files
import java.nio.file.Path

/**
 * Compiles [modules] (dependencies first, the served app last) to klibs and links the app to ES modules, inside this JVM through the Kotlin Build Tools API.
 * Keeping the compiler loaded and linking with a persistent incremental cache, one file per Kotlin module, takes a Kotlin edit on the `hello` example from the
 * toolchain's 50 s to about 3 s of build (median of 12 builds), see docs/dev-server.md. Each library is linked once into its own file and left alone after.
 *
 * The toolchain does not do this: its link writes one file per source file, which the compiler 2.4.20 emits with broken relative imports for the Compose
 * runtime, so its output does not load in a browser. The toolchain is only asked for the resolved libraries of the app.
 */
class KotlinJsBuild(
	private val modules: List<KotlinModule>,
	projectDir: Path,
	private val toolchain: Toolchain,
	private val mavenCache: Path,
) : Build {
	private val app = modules.last()
	private val work = projectDir.resolve("build/lithe-dev/${app.name}")
	private val klibs = work.resolve("klib")
	private val cache = work.resolve("cache")

	/** What the server serves, the entry is `<app>.mjs`. */
	val output: Path = work.resolve("out")

	private val toolchains = KotlinToolchains.loadImplementation(KotlinToolchains::class.java.classLoader)
	private val js = toolchains.getToolchain(JsPlatformToolchain::class.java)
	private val session = toolchains.createBuildSession()
	private val policy = toolchains.createInProcessExecutionPolicy()

	private val compiled = mutableMapOf<KotlinModule, List<String>>()
	private var resolvedFor: List<List<String>>? = null
	private var libraries = emptyList<Path>()

	init {
		Files.createDirectories(klibs)
		Files.createDirectories(output)
	}

	override fun run(): BuildResult {
		val start = System.nanoTime()
		val log = StringBuilder()
		val ok = try {
			compileAndLink(log)
		} catch (e: IllegalStateException) {
			log.appendLine(e.message)
			false
		}
		return BuildResult(ok, log.toString().trim(), (System.nanoTime() - start) / 1_000_000)
	}

	override fun destroy() = session.close()

	private fun compileAndLink(log: StringBuilder): Boolean {
		val libraries = libraries()
		var relink = !Files.isRegularFile(output.resolve("${app.name}.mjs"))
		val rebuilt = mutableSetOf<KotlinModule>()
		for (module in modules) {
			val stamp = module.stamp()
			if (compiled[module] == stamp && module.dependencies.none { it in rebuilt } && Files.isRegularFile(klib(module))) continue
			if (!compile(module, libraries, log)) return false
			compiled[module] = stamp
			rebuilt += module
			relink = true
		}
		return !relink || link(libraries, log)
	}

	/** The toolchain resolves the libraries, which takes a few seconds, so it only runs again when a `module.yaml` changed. */
	private fun libraries(): List<Path> {
		val stamp = modules.map { listOf("${Files.getLastModifiedTime(it.dir.resolve("module.yaml"))}") }
		if (stamp != resolvedFor) {
			val tree = toolchain.run("show", "dependencies", "--module=${app.name}")
			check(tree.ok) { "Cannot resolve the dependencies of ${app.name}:\n${tree.log}" }
			libraries = klibsOf(tree.log, mavenCache, if (modules.any { Files.isDirectory(it.dir.resolve("composeResources")) }) emptySet() else UNUSED_RESOURCES)
			check(libraries.isNotEmpty()) { "No klib of ${app.name} found in $mavenCache, pass --toolchain-cache" }
			resolvedFor = stamp
		}
		return libraries
	}

	private fun compile(module: KotlinModule, libraries: List<Path>, log: StringBuilder): Boolean {
		/** The destination is a directory: the klib is written to it as `<module>.klib`, which [klib] points to. */
		val arguments = js.jsKlibCompilationOperationBuilder(module.sources, klibs)
		/** Raw strings first: applying them after the typed arguments replaced the module name. */
		if (module.multiplatform) {
			arguments.compilerArguments.applyArgumentStrings(listOf("-Xmulti-platform", "-Xcommon-sources=" + module.commonSources.joinToString(",")))
		}
		arguments.compilerArguments[CommonJsAndWasmArguments.X_IR_MODULE_NAME] = module.name
		arguments.compilerArguments[CommonJsAndWasmArguments.IR_OUTPUT_NAME] = module.name
		arguments.compilerArguments[CommonJsAndWasmArguments.LIBRARIES] = modules.takeWhile { it != module }.map(::klib) + libraries
		if (module.compose) arguments.compilerArguments[CommonCompilerArguments.COMPILER_PLUGINS] = listOf(composePlugin())
		return execute(arguments.build(), log)
	}

	private fun link(libraries: List<Path>, log: StringBuilder): Boolean {
		val arguments = js.jsLinkingOperationBuilder(klib(app), output)
		arguments.compilerArguments[CommonJsAndWasmArguments.IR_OUTPUT_NAME] = app.name
		arguments.compilerArguments[CommonJsAndWasmArguments.LIBRARIES] = modules.dropLast(1).map(::klib) + libraries
		arguments.compilerArguments[JsCompilerLinkingArguments.MODULE_KIND] = JsModuleKind.ES
		arguments.compilerArguments[JsCompilerLinkingArguments.TARGET] = JsEcmaVersion.ES2015
		arguments.compilerArguments[CommonJsAndWasmCompilerLinkingArguments.MAIN] = JsMainCallMode.CALL
		arguments.compilerArguments[CommonJsAndWasmCompilerLinkingArguments.X_CACHE_DIRECTORY] = cache
		arguments.compilerArguments[JsCompilerLinkingArguments.X_IR_PER_MODULE] = true
		return execute(arguments.build(), log)
	}

	private fun execute(operation: BuildOperation<CompilationResult>, log: StringBuilder) =
		session.executeOperation(operation, policy, Messages(log)) == CompilationResult.COMPILATION_SUCCESS

	private fun klib(module: KotlinModule) = klibs.resolve("${module.name}.klib")

	/** The toolchain downloads the plugin with the first compile of a module that uses Compose. */
	private fun composePlugin(): CompilerPlugin {
		val version = toolchains.getCompilerVersion()
		val jar = mavenCache.resolve("org/jetbrains/kotlin/kotlin-compose-compiler-plugin-embeddable/$version/kotlin-compose-compiler-plugin-embeddable-$version.jar")
		check(Files.isRegularFile(jar)) { "Compose compiler plugin not found: $jar. Build ${app.name} once with the toolchain so it downloads the plugin." }
		val options = listOf("generateFunctionKeyMetaAnnotations" to "true", "sourceInformation" to "false")
		return CompilerPlugin("androidx.compose.compiler.plugins.kotlin", listOf(jar), options.map { (key, value) -> CompilerPluginOption(key, value) }, emptySet())
	}

	private companion object {
		/**
		 * `compose: enabled` makes the toolchain depend on the Compose resources library, which brings Compose UI, foundation and skiko, and nothing uses
		 * them unless a module has a `composeResources` folder. Linking them gave 49 files (15 MB) instead of 11 (5.4 MB) and a median build of 4.5 s instead of 3.2 s.
		 */
		val UNUSED_RESOURCES = setOf("components-resources-js")
	}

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
