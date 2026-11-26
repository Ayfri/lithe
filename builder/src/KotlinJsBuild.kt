@file:OptIn(ExperimentalBuildToolsApi::class, ExperimentalCompilerArgument::class)

package io.github.ayfri.lithe.builder

import org.jetbrains.kotlin.buildtools.api.ExperimentalBuildToolsApi
import org.jetbrains.kotlin.buildtools.api.arguments.CommonCompilerArguments
import org.jetbrains.kotlin.buildtools.api.arguments.CommonJsAndWasmArguments
import org.jetbrains.kotlin.buildtools.api.arguments.CommonJsAndWasmCompilerLinkingArguments
import org.jetbrains.kotlin.buildtools.api.arguments.ExperimentalCompilerArgument
import org.jetbrains.kotlin.buildtools.api.arguments.JsCompilerLinkingArguments
import org.jetbrains.kotlin.buildtools.api.arguments.enums.JsEcmaVersion
import org.jetbrains.kotlin.buildtools.api.arguments.enums.JsMainCallMode
import org.jetbrains.kotlin.buildtools.api.arguments.enums.JsModuleKind
import org.jetbrains.kotlin.buildtools.api.js.JsPlatformToolchain
import java.nio.file.Files
import java.nio.file.Path

/**
 * Compiles [modules] to klibs in [work] and links the app to ES modules, the entry is `<outputName>.mjs` in [output].
 *
 * The dev link writes one file per Kotlin module with a persistent incremental cache, so each library is linked once and left alone after: keeping the
 * compiler loaded this way takes a Kotlin edit on the `hello` example from the toolchain's 50 s to about 3 s of build (median of 12 builds), see
 * docs/dev-server.md. The [release] link writes the whole program to one file without the dead code.
 *
 * The toolchain does not do this: its link writes one file per source file, which the compiler 2.4.21 emits with broken relative imports for the Compose
 * runtime, so its output does not load in a browser.
 */
class KotlinJsBuild(
	modules: List<KotlinModule>,
	work: Path,
	toolchain: Toolchain,
	mavenCache: Path,
	private val release: Boolean = false,
	private val outputName: String = modules.last().name,
	private val generated: Map<KotlinModule, List<Path>> = emptyMap(),
) : KotlinCompile(modules, toolchain, mavenCache), Build {
	private val klibs = work.resolve("klib")
	private val cache = work.resolve("cache")

	/** What the server serves. */
	val output: Path = work.resolve("out")

	private val js = toolchains.getToolchain(JsPlatformToolchain::class.java)

	private val compiled = mutableMapOf<KotlinModule, List<String>>()
	private var resolvedFor: List<List<String>>? = null
	private var libraries = emptyList<Path>()

	init {
		Files.createDirectories(klibs)
		Files.createDirectories(output)
	}

	override fun run() = buildResult { compileAndLink() }

	override fun destroy() = close()

	context(_: StringBuilder)
	private fun compileAndLink(): Boolean {
		val libraries = libraries()
		var relink = !Files.isRegularFile(output.resolve("$outputName.mjs"))
		val rebuilt = mutableSetOf<KotlinModule>()
		for (module in modules) {
			val stamp = module.stamp()
			if (compiled[module] == stamp && module.dependencies.none { it in rebuilt } && Files.isRegularFile(klib(module))) continue
			if (!timed("compile js ${module.name}") { compile(module, libraries) }) return false
			compiled[module] = stamp
			rebuilt += module
			relink = true
		}
		return !relink || timed("link js") { link(libraries) }
	}

	/** The toolchain resolves the libraries, which takes a few seconds, so it only runs again when a `module.yaml` changed. */
	context(_: StringBuilder)
	private fun libraries(): List<Path> {
		val stamp = modules.map { listOf("${Files.getLastModifiedTime(it.dir.resolve("module.yaml"))}") }
		if (stamp != resolvedFor) {
			libraries = resolve("klib", "components-resources-js")
			resolvedFor = stamp
		}
		return libraries
	}

	context(_: StringBuilder)
	private fun compile(module: KotlinModule, libraries: List<Path>): Boolean {
		/** The destination is a directory: the klib is written to it as `<module>.klib`, which [klib] points to. */
		val arguments = js.jsKlibCompilationOperationBuilder(module.sources("js") + generated[module].orEmpty(), klibs)
		/** Raw strings first: applying them after the typed arguments replaced the module name. */
		if (module.multiplatform) {
			arguments.compilerArguments.applyArgumentStrings(listOf("-Xmulti-platform", "-Xcommon-sources=" + module.commonSources.joinToString(",")))
		}
		arguments.compilerArguments[CommonJsAndWasmArguments.X_IR_MODULE_NAME] = module.name
		arguments.compilerArguments[CommonJsAndWasmArguments.IR_OUTPUT_NAME] = module.name
		arguments.compilerArguments[CommonJsAndWasmArguments.LIBRARIES] = modules.takeWhile { it != module }.map(::klib) + libraries
		if (module.compose) arguments.compilerArguments[CommonCompilerArguments.COMPILER_PLUGINS] = listOf(composePlugin())
		return execute(arguments.build())
	}

	context(_: StringBuilder)
	private fun link(libraries: List<Path>): Boolean {
		val arguments = js.jsLinkingOperationBuilder(klib(app), output)
		arguments.compilerArguments[CommonJsAndWasmArguments.IR_OUTPUT_NAME] = outputName
		arguments.compilerArguments[CommonJsAndWasmArguments.LIBRARIES] = modules.dropLast(1).map(::klib) + libraries
		arguments.compilerArguments[JsCompilerLinkingArguments.MODULE_KIND] = JsModuleKind.ES
		arguments.compilerArguments[JsCompilerLinkingArguments.TARGET] = JsEcmaVersion.ES2015
		arguments.compilerArguments[CommonJsAndWasmCompilerLinkingArguments.MAIN] = JsMainCallMode.CALL
		if (release) arguments.compilerArguments[CommonJsAndWasmCompilerLinkingArguments.X_IR_DCE] = true
		else {
			arguments.compilerArguments[CommonJsAndWasmCompilerLinkingArguments.X_CACHE_DIRECTORY] = cache
			arguments.compilerArguments[JsCompilerLinkingArguments.X_IR_PER_MODULE] = true
		}
		return execute(arguments.build())
	}

	private fun klib(module: KotlinModule) = klibs.resolve("${module.name}.klib")
}
