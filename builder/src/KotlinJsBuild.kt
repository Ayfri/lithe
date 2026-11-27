@file:OptIn(ExperimentalBuildToolsApi::class, ExperimentalCompilerArgument::class)

package io.github.ayfri.lithe.builder

import io.github.ayfri.lithe.workspace.KotlinModule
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
 * Compiles [modules] to klibs and links the app to ES modules, the entry is `<outputName>.mjs` in [output].
 *
 * The dev build keeps its klibs in [work] and writes one file per Kotlin module with a persistent incremental cache, so each library is linked once and
 * left alone after: with the compiler kept loaded, a Kotlin edit on the `hello` example takes about 1 s of build (median of 12 builds), see
 * docs/dev-server.md. The [release] build links the whole program to one file without the dead code, minifies it with [Esbuild], and reuses every step of
 * the shared cache whose inputs are unchanged.
 *
 * The toolchain does neither: it starts a new JVM for every build and links one file per source file, which the compiler 2.4.21 emits with broken relative
 * imports for the Compose runtime, so the output of a module that uses Compose does not load in a browser.
 */
class KotlinJsBuild(
	modules: List<KotlinModule>,
	work: Path,
	toolchain: Toolchain,
	mavenCache: Path,
	private val release: Boolean = false,
	private val outputName: String = modules.last().name,
) : KotlinCompile(modules, toolchain, mavenCache), Build {
	/** The sources the build compiles with the ones of each module. */
	var generated = emptyMap<KotlinModule, List<Path>>()

	private val klibs = work.resolve("klib")
	/**
	 * The incremental cache of the compiler 2.4.21 doesn't notice a change of `-Xes-long-as-bigint`, and linking over one made without it would mix the two
	 * kinds of `Long`, so the folder is named after it.
	 */
	private val linkCache = work.resolve("cache-bigint")

	/** The linked app: what the server serves, or after a successful [release] build its folder in the shared cache. */
	var output: Path = work.resolve("out")
		private set

	private val js = toolchains.getToolchain(JsPlatformToolchain::class.java)

	private val compiled = mutableMapOf<KotlinModule, List<String>>()
	private var resolvedFor: List<List<String>>? = null
	private var libraries = emptyList<Path>()

	init {
		if (!release) {
			Files.createDirectories(klibs)
			Files.createDirectories(output)
		}
	}

	override fun run() = buildResult { if (release) releaseBuild(libraries()) else devBuild(libraries()) }

	override fun destroy() = close()

	context(_: StringBuilder)
	private fun releaseBuild(libraries: List<Path>): Boolean {
		val klibs = ArrayList<Path>()
		val keys = ArrayList<String>()
		for (module in modules) {
			val sources = generated[module].orEmpty()
			val key = compileKey("js", module, sources, keys, libraries)
			val folder = timed("compile js ${module.name}") {
				cache.folder("js-${module.name}", key) { compile(module, klibs, libraries, it) }
			} ?: return false
			klibs.add(folder.resolve("${module.name}.klib"))
			keys += key
		}
		val linkKey = contentKey { add(keys, libraries, outputName) }
		val linked = timed("link js") { cache.folder("link-${app.name}", linkKey) { link(klibs, libraries, it) } } ?: return false
		val esbuild = Esbuild(cache)
		val minifyKey = contentKey { add(linkKey, esbuild.key) }
		output = timed("minify") {
			cache.folder("minify-${app.name}", minifyKey) { esbuild.minify(linked.resolve("$outputName.mjs"), it.resolve("$outputName.mjs")) }
		} ?: return false
		return true
	}

	context(_: StringBuilder)
	private fun devBuild(libraries: List<Path>): Boolean {
		var relink = !Files.isRegularFile(output.resolve("$outputName.mjs"))
		val rebuilt = mutableSetOf<KotlinModule>()
		for (module in modules) {
			val stamp = module.stamp(generated[module].orEmpty())
			if (compiled[module] == stamp && module.dependencies.none { it in rebuilt } && Files.isRegularFile(klib(module))) continue
			val upstream = modules.takeWhile { it != module }.map(::klib)
			if (!timed("compile js ${module.name}") { compile(module, upstream, libraries, klibs) }) return false
			compiled[module] = stamp
			rebuilt += module
			relink = true
		}
		return !relink || timed("link js") { link(modules.map(::klib), libraries, output) }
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
	private fun compile(module: KotlinModule, upstream: List<Path>, libraries: List<Path>, destination: Path): Boolean {
		/** The destination is a directory: the klib is written to it as `<module>.klib`. */
		val arguments = js.jsKlibCompilationOperationBuilder(module.sources("js") + generated[module].orEmpty(), destination)
		/** Raw strings first: applying them after the typed arguments replaced the module name. */
		if (module.multiplatform) {
			arguments.compilerArguments.applyArgumentStrings(listOf("-Xmulti-platform", "-Xcommon-sources=" + module.commonSources.joinToString(",")))
		}
		arguments.compilerArguments[CommonJsAndWasmArguments.X_IR_MODULE_NAME] = module.name
		arguments.compilerArguments[CommonJsAndWasmArguments.IR_OUTPUT_NAME] = module.name
		arguments.compilerArguments[CommonJsAndWasmArguments.LIBRARIES] = upstream + libraries
		if (module.compose) arguments.compilerArguments[CommonCompilerArguments.COMPILER_PLUGINS] = listOf(composePlugin())
		return execute(arguments.build())
	}

	context(_: StringBuilder)
	private fun link(klibs: List<Path>, libraries: List<Path>, destination: Path): Boolean {
		/** The app is the last klib. */
		val arguments = js.jsLinkingOperationBuilder(klibs.last(), destination)
		arguments.compilerArguments[CommonJsAndWasmArguments.IR_OUTPUT_NAME] = outputName
		arguments.compilerArguments[CommonJsAndWasmArguments.LIBRARIES] = klibs.dropLast(1) + libraries
		arguments.compilerArguments[JsCompilerLinkingArguments.MODULE_KIND] = JsModuleKind.ES
		arguments.compilerArguments[JsCompilerLinkingArguments.TARGET] = JsEcmaVersion.ES2015
		arguments.compilerArguments[CommonJsAndWasmCompilerLinkingArguments.MAIN] = JsMainCallMode.CALL
		/** In both builds, so a `Long` is the same value in each. It drops the classes that emulate 64-bit integers. */
		arguments.compilerArguments[JsCompilerLinkingArguments.X_ES_LONG_AS_BIGINT] = true
		if (release) {
			arguments.compilerArguments[CommonJsAndWasmCompilerLinkingArguments.X_IR_DCE] = true
			arguments.compilerArguments[JsCompilerLinkingArguments.X_IR_MINIMIZED_MEMBER_NAMES] = true
			arguments.compilerArguments[JsCompilerLinkingArguments.X_IR_GENERATE_INLINE_ANONYMOUS_FUNCTIONS] = true
		} else {
			arguments.compilerArguments[CommonJsAndWasmCompilerLinkingArguments.X_CACHE_DIRECTORY] = linkCache
			arguments.compilerArguments[JsCompilerLinkingArguments.X_IR_PER_MODULE] = true
		}
		return execute(arguments.build())
	}

	private fun klib(module: KotlinModule) = klibs.resolve("${module.name}.klib")
}
