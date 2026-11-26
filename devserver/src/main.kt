package io.github.ayfri.lithe.devserver

import java.nio.file.Path
import kotlin.system.exitProcess

fun main(args: Array<String>) {
	val options = try {
		DevServerOptions.parse(args.toList(), Path.of("").toAbsolutePath())
	} catch (e: IllegalArgumentException) {
		System.err.println("${e.message}\n\n${DevServerOptions.USAGE}")
		exitProcess(2)
	}
	try {
		val build = options.moduleDir?.let {
			KotlinJsBuild(loadModules(it), options.projectDir, Toolchain(options.wrapper, options.projectDir), options.toolchainCache.resolve(".m2.cache"))
		}
		val server = DevServer(options, build)
		server.start()
		Runtime.getRuntime().addShutdownHook(Thread(server::close))
		println("Serving ${options.roots.joinToString()} at http://${options.host}:${server.port}/")
		server.initialBuild()
		server.watch()
	} catch (e: Exception) {
		/** The HTTP server threads are not daemons: without the exit, a failure here would leave the process serving with nothing watching. */
		System.err.println(e.message ?: e)
		exitProcess(1)
	}
}
