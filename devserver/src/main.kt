package io.github.ayfri.lithe.devserver

import io.github.ayfri.lithe.builder.KotlinJsBuild
import io.github.ayfri.lithe.builder.SiteBuild
import io.github.ayfri.lithe.builder.Toolchain
import io.github.ayfri.lithe.workspace.loadModules
import java.nio.file.Path
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.seconds

fun main(args: Array<String>) {
	val options = try {
		DevServerOptions.parse(args.toList(), Path.of("").toAbsolutePath())
	} catch (e: IllegalArgumentException) {
		System.err.println("${e.message}\n\n${DevServerOptions.USAGE}")
		exitProcess(2)
	}
	try {
		val build = options.moduleDir?.let {
			val toolchain = Toolchain(options.wrapper, options.projectDir)
			val mavenCache = options.toolchainCache.resolve(".m2.cache")
			if (options.site) SiteBuild(it, options.projectDir, toolchain, mavenCache, sourceMaps = true, release = false, renderTimeout = 30.seconds)
			else KotlinJsBuild(loadModules(it), options.projectDir.resolve("build/lithe-dev/${it.fileName}"), toolchain, mavenCache)
		}
		val server = DevServer(options, build)
		server.start()
		Runtime.getRuntime().addShutdownHook(Thread(server::close))
		println("Serving ${options.roots.joinToString()} at http://${options.host}:${server.port}/")
		server.initialBuild()
		server.watch()
	} catch (e: Throwable) {
		/** The HTTP server threads are not daemons: without the exit, a failure here, an `Error` too, would leave the process serving with nothing watching. */
		System.err.println(e.message ?: e)
		exitProcess(1)
	}
}
