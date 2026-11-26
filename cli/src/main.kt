package io.github.ayfri.lithe.cli

import io.github.ayfri.lithe.builder.SiteBuild
import io.github.ayfri.lithe.builder.Toolchain
import io.github.ayfri.lithe.builder.defaultToolchainCache
import io.github.ayfri.lithe.builder.toolchainWrapper
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.system.exitProcess

private const val USAGE = """Usage: cli <module dir>

Builds the static site of a module into build/lithe/<module>/dist. Run it from the project directory, which holds the kotlin wrapper."""

fun main(args: Array<String>) {
	val project = Path.of("").toAbsolutePath()
	val module = args.singleOrNull()?.let { project.resolve(it).normalize() }
	val wrapper = toolchainWrapper(project)
	if (module == null || !wrapper.exists()) {
		System.err.println(USAGE)
		exitProcess(2)
	}
	val build = SiteBuild(module, project, Toolchain(wrapper, project), defaultToolchainCache().resolve(".m2.cache"))
	val result = build.run()
	println(result.log)
	if (!result.ok) exitProcess(1)
	println("Built ${build.dist} in ${result.millis} ms")
}
