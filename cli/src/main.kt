package io.github.ayfri.lithe.cli

import io.github.ayfri.lithe.builder.SiteBuild
import io.github.ayfri.lithe.builder.Toolchain
import io.github.ayfri.lithe.builder.defaultToolchainCache
import io.github.ayfri.lithe.builder.toolchainWrapper
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.system.exitProcess

private const val SOURCE_MAPS = "--source-maps"
private const val STRIP_COMMENTS = "--strip-comments"

private const val USAGE = """Usage: cli <module dir> [$SOURCE_MAPS] [$STRIP_COMMENTS]

Builds the static site of a module into build/lithe/<module>/dist. Run it from the project directory, which holds the kotlin wrapper.

  $SOURCE_MAPS       Point the errors of the Kotlin compiler at the .lithe files.
  $STRIP_COMMENTS    Leave the HTML comments of the components out of the page."""

fun main(args: Array<String>) {
	val project = Path.of("").toAbsolutePath()
	val module = args.singleOrNull { it != SOURCE_MAPS && it != STRIP_COMMENTS }?.let { project.resolve(it).normalize() }
	val wrapper = toolchainWrapper(project)
	if (module == null || !wrapper.exists()) {
		System.err.println(USAGE)
		exitProcess(2)
	}
	val cache = defaultToolchainCache().resolve(".m2.cache")
	val toolchain = Toolchain(wrapper, project)
	val build = SiteBuild(module, project, toolchain, cache, comments = STRIP_COMMENTS !in args, sourceMaps = SOURCE_MAPS in args)
	val result = build.run()
	build.destroy()
	println(result.log)
	if (!result.ok) exitProcess(1)
	println("Built ${build.dist} in ${result.millis} ms")
}
