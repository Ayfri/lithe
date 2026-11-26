@file:OptIn(ExperimentalBuildToolsApi::class, ExperimentalCompilerArgument::class)

package io.github.ayfri.lithe.builder

import org.jetbrains.kotlin.buildtools.api.ExperimentalBuildToolsApi
import org.jetbrains.kotlin.buildtools.api.arguments.CommonCompilerArguments
import org.jetbrains.kotlin.buildtools.api.arguments.ExperimentalCompilerArgument
import org.jetbrains.kotlin.buildtools.api.arguments.JvmCompilerArguments
import org.jetbrains.kotlin.buildtools.api.jvm.JvmPlatformToolchain
import java.nio.file.Files
import java.nio.file.Path

/** Compiles [modules] and their [generated] sources to class folders in [work], for static rendering. */
class KotlinJvmBuild(
	modules: List<KotlinModule>,
	private val work: Path,
	toolchain: Toolchain,
	mavenCache: Path,
	private val generated: Map<KotlinModule, List<Path>>,
) : KotlinCompile(modules, toolchain, mavenCache) {
	private val jvm = toolchains.getToolchain(JvmPlatformToolchain::class.java)

	/** The classpath that runs the app, or null with the errors in the build log. */
	context(_: StringBuilder)
	fun classpath(): List<Path>? {
		val libraries = resolve("jar", "components-resources", "--platform-group=jvm", "--scope=runtime")
		val outputs = ArrayList<Path>()
		for (module in modules) {
			val output = work.resolve(module.name)
			output.toFile().deleteRecursively()
			Files.createDirectories(output)
			val arguments = jvm.jvmCompilationOperationBuilder(module.sources("jvm") + generated[module].orEmpty(), output)
			/** Raw strings first, like in the JS build. The compiler runs on the toolchain's JDK 25, and Compose needs a recent target. */
			val raw = mutableListOf("-jvm-target", "25")
			if (module.multiplatform) raw += listOf("-Xmulti-platform", "-Xcommon-sources=" + module.commonSources.joinToString(","))
			arguments.compilerArguments.applyArgumentStrings(raw)
			arguments.compilerArguments[JvmCompilerArguments.MODULE_NAME] = module.name
			arguments.compilerArguments[JvmCompilerArguments.NO_STDLIB] = true
			arguments.compilerArguments[JvmCompilerArguments.NO_REFLECT] = true
			arguments.compilerArguments[JvmCompilerArguments.CLASSPATH] = outputs + libraries
			if (module.compose) arguments.compilerArguments[CommonCompilerArguments.COMPILER_PLUGINS] = listOf(composePlugin())
			if (!timed("compile jvm ${module.name}") { execute(arguments.build()) }) return null
			/** `add`, since a `Path` is an `Iterable<Path>` of its segments, which `+=` would add one by one. */
			outputs.add(output)
		}
		return outputs + libraries
	}
}
