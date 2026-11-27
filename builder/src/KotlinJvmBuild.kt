@file:OptIn(ExperimentalBuildToolsApi::class, ExperimentalCompilerArgument::class)

package io.github.ayfri.lithe.builder

import io.github.ayfri.lithe.workspace.KotlinModule
import org.jetbrains.kotlin.buildtools.api.ExperimentalBuildToolsApi
import org.jetbrains.kotlin.buildtools.api.arguments.CommonCompilerArguments
import org.jetbrains.kotlin.buildtools.api.arguments.ExperimentalCompilerArgument
import org.jetbrains.kotlin.buildtools.api.arguments.JvmCompilerArguments
import org.jetbrains.kotlin.buildtools.api.jvm.JvmPlatformToolchain
import java.nio.file.Path

/** Compiles [modules] and their [generated] sources to class folders in the shared cache, for static rendering. */
class KotlinJvmBuild(modules: List<KotlinModule>, toolchain: Toolchain, mavenCache: Path) : KotlinCompile(modules, toolchain, mavenCache) {
	private val jvm = toolchains.getToolchain(JvmPlatformToolchain::class.java)

	/** The sources the build compiles with the ones of each module. */
	var generated = emptyMap<KotlinModule, List<Path>>()

	/** The classpath that runs the app, or null with the errors in the build log. */
	context(_: StringBuilder)
	fun classpath(): List<Path>? {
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
			} ?: return null
			/** `add`, since a `Path` is an `Iterable<Path>` of its segments, which `+=` would add one by one. */
			outputs.add(output)
			keys += key
		}
		return outputs + libraries
	}

	context(_: StringBuilder)
	private fun compile(module: KotlinModule, sources: List<Path>, classpath: List<Path>, output: Path): Boolean {
		val arguments = jvm.jvmCompilationOperationBuilder(sources, output)
		/** Raw strings first, like in the JS build. The compiler runs on the toolchain's JDK 25, and Compose needs a recent target. */
		val raw = mutableListOf("-jvm-target", "25")
		if (module.multiplatform) raw += listOf("-Xmulti-platform", "-Xcommon-sources=" + module.commonSources.joinToString(","))
		arguments.compilerArguments.applyArgumentStrings(raw)
		arguments.compilerArguments[JvmCompilerArguments.MODULE_NAME] = module.name
		arguments.compilerArguments[JvmCompilerArguments.NO_STDLIB] = true
		arguments.compilerArguments[JvmCompilerArguments.NO_REFLECT] = true
		arguments.compilerArguments[JvmCompilerArguments.CLASSPATH] = classpath
		if (module.compose) arguments.compilerArguments[CommonCompilerArguments.COMPILER_PLUGINS] = listOf(composePlugin())
		return execute(arguments.build())
	}
}
