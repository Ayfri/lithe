@file:OptIn(ExperimentalBuildToolsApi::class, ExperimentalCompilerArgument::class, DelicateBuildToolsApi::class)

package io.github.ayfri.lithe.builder

import io.github.ayfri.lithe.workspace.Esbuild
import io.github.ayfri.lithe.workspace.KotlinModule
import io.github.ayfri.lithe.workspace.contentKey
import org.jetbrains.kotlin.buildtools.api.DelicateBuildToolsApi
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
import java.nio.file.StandardCopyOption

/**
 * Compiles [modules] to klibs and links the app to ES modules, the entry is `<outputName>.mjs` in [output].
 *
 * The dev build keeps its klibs in [work] and writes one file per Kotlin module with a persistent incremental cache, so each library is linked once and
 * left alone after: with the compiler kept loaded, a Kotlin edit on the `hello` example reaches the browser in about 1.2 s. The
 * [release] build links the whole program to one file without the dead code, minifies it with [Esbuild], and reuses every step of the shared cache whose
 * inputs are unchanged.
 *
 * The toolchain does neither: it starts a new JVM for every build and links one file per source file, which the compiler 2.5.0 emits with broken relative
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
	/** Named after the target, which sets what a `Long` is, so a cache made for another one is never linked over. */
	private val linkCache = work.resolve("cache-es2020")

	/** The linked app: what the server serves, or after a successful [release] build its folder in the shared cache. */
	var output: Path = work.resolve("out")
		private set

	private val js = toolchains.getToolchain(JsPlatformToolchain::class.java)

	/** What each module was last compiled from, for the dev build. */
	private val compiled = HashMap<KotlinModule, List<String>>()

	/** Whether [output] holds the current klibs, false until a link passes. */
	private var linked = false

	/** Whether every module of a dev build compiled once. */
	private var warm = false

	init {
		if (!release) {
			Files.createDirectories(klibs)
			Files.createDirectories(output)
		}
	}

	override fun run() = buildResult {
		val libraries = resolve("klib", "components-resources-js")
		if (release) releaseBuild(libraries) else devBuild(libraries)
	}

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
		val keys = ArrayList<String>()
		for (module in modules) {
			/**
			 * Until every module compiled once, the dependencies of the app come from the shared cache, which a site build or another dev server may have filled:
			 * `runtime` takes 8.6 s to compile, and a start of the server on `hello` takes 5.4 s instead of 10.9 s. The trade-off: the first edit of a dependency
			 * then compiles with a colder compiler, 7.8 s instead of 5.0 s for `runtime`, while the first edit of the app stays within the noise (2.1 s against
			 * 2.0 s). Later only an edit compiles the dependencies, which stays out of the cache, so it doesn't push the outputs of the site builds out.
			 */
			val key = if (warm || module == app) null else compileKey("js", module, generated[module].orEmpty(), keys, libraries).also(keys::add)
			val stamp = module.stamp(generated[module].orEmpty()) + libraries.map(Path::toString)
			if (compiled[module] == stamp && Files.isRegularFile(klib(module))) continue
			linked = false
			/** The ones that depend on it are compiled against its old klib, even if this build stops before it gets to them. */
			compiled -= modules.filter { module in it.dependencies } + module
			val upstream = modules.takeWhile { it != module }.map(::klib)
			val passed = timed("compile js ${module.name}") {
				if (key == null) compile(module, upstream, libraries, klibs)
				else cache.folder("js-${module.name}", key) { compile(module, upstream, libraries, it) }
					?.also { Files.copy(it.resolve(klib(module).fileName), klib(module), StandardCopyOption.REPLACE_EXISTING) } != null
			}
			if (!passed) return false
			compiled[module] = stamp
		}
		warm = true
		if (!linked) linked = timed("link js") { link(modules.map(::klib), libraries, output) && entry() }
		return linked
	}

	/**
	 * Makes sure the dev link has its entry `<outputName>.mjs`. A link that starts from the cache an earlier process left names the app after its module,
	 * `kotlin_todo.mjs`, whatever the output name, and removes the entry (Kotlin 2.5.0): the entry then imports that file, which calls `main` as it loads.
	 */
	context(log: StringBuilder)
	private fun entry(): Boolean {
		val entry = output.resolve("$outputName.mjs")
		if (Files.exists(entry)) return true
		val named = output.resolve("kotlin_${app.name.replace('-', '_')}.mjs")
		if (!Files.exists(named)) {
			log.appendLine("The link wrote neither ${entry.fileName} nor ${named.fileName}")
			return false
		}
		Files.writeString(entry, "import \"./${named.fileName}\";\n")
		return true
	}

	context(_: StringBuilder)
	private fun compile(module: KotlinModule, upstream: List<Path>, libraries: List<Path>, destination: Path): Boolean {
		/** The destination is a directory: the klib is written to it as `<module>.klib`. */
		val arguments = js.jsKlibCompilationOperationBuilder(module.sources("js") + generated[module].orEmpty(), destination)
		/** Raw strings first: applying them after the typed arguments replaced the module name. */
		arguments.compilerArguments.applyCommandLineArguments(module.multiplatformArguments)
		arguments.compilerArguments[CommonJsAndWasmArguments.X_IR_MODULE_NAME] = module.name
		arguments.compilerArguments[CommonJsAndWasmArguments.IR_OUTPUT_NAME] = module.name
		arguments.compilerArguments[CommonJsAndWasmArguments.LIBRARIES] = upstream + libraries
		plugins(module)?.let { arguments.compilerArguments[CommonCompilerArguments.COMPILER_PLUGINS] = it }
		return execute(arguments.build())
	}

	context(_: StringBuilder)
	private fun link(klibs: List<Path>, libraries: List<Path>, destination: Path): Boolean {
		/** The app is the last klib. */
		val arguments = js.jsLinkingOperationBuilder(klibs.last(), destination)
		arguments.compilerArguments[CommonJsAndWasmArguments.IR_OUTPUT_NAME] = outputName
		arguments.compilerArguments[CommonJsAndWasmArguments.LIBRARIES] = klibs.dropLast(1) + libraries
		arguments.compilerArguments[JsCompilerLinkingArguments.MODULE_KIND] = JsModuleKind.ES
		/** In both builds, so a `Long` is the same value in each: from ES2020 it is a `bigint`, without the classes that emulate 64-bit integers. */
		arguments.compilerArguments[JsCompilerLinkingArguments.TARGET] = JsEcmaVersion.ES2020
		arguments.compilerArguments[CommonJsAndWasmCompilerLinkingArguments.MAIN] = JsMainCallMode.CALL
		/** Every Baseline browser has what the compiler fills in, and esbuild can't tell a polyfill from code with an effect, so it would keep them. */
		arguments.compilerArguments[JsCompilerLinkingArguments.X_GENERATE_POLYFILLS] = false
		if (release) {
			arguments.compilerArguments[CommonJsAndWasmCompilerLinkingArguments.X_IR_DCE] = true
			/** Experimental in 2.5.0. It drops the stores to fields nothing reads and the unused globals they keep: `todo` is 269 bytes smaller with Brotli. */
			arguments.compilerArguments[CommonJsAndWasmCompilerLinkingArguments.X_ENABLE_ADVANCED_OPTIMIZATIONS] = true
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
