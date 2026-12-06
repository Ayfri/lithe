package io.github.ayfri.lithe.e2e

import com.sun.net.httpserver.HttpServer
import io.github.ayfri.lithe.builder.SiteBuild
import io.github.ayfri.lithe.builder.Toolchain
import io.github.ayfri.lithe.builder.defaultToolchainCache
import io.github.ayfri.lithe.builder.toolchainWrapper
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.fileSize
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.io.path.readText

/** Tests run from the module folder, the project is one level up. */
val project: Path = Path.of("..").toAbsolutePath().normalize()

/**
 * Test classes run in parallel, so the examples build side by side, which holds this lock shared. A page is tested and measured while holding it alone,
 * so no build slows the browser down. It is fair, so a page waiting to be tested is not starved by new builds.
 */
val quiet = ReentrantReadWriteLock(true)

/** A built example, [dist] is served on a free local port for the time of a test. */
class Site(val dist: Path, val buildMillis: Long) {
	/** Serves [dist] while [test] runs, which gets the URL of the page. [page] rewrites `index.html` on the way, and [client] `app.mjs`. */
	fun <T> serve(page: (String) -> String = { it }, client: (String) -> String = { it }, test: (url: String) -> T): T {
		val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		server.executor = Executors.newVirtualThreadPerTaskExecutor()
		server.createContext("/") { exchange ->
			exchange.use {
				val path = exchange.requestURI.path
				/** A path without extension is a route of the app, which a static host answers with the page, like the dev server does. */
				val route = '.' !in path.substringAfterLast('/')
				val file = dist.resolve(if (route) "index.html" else path.removePrefix("/")).normalize()
				if (!file.startsWith(dist) || !file.exists()) exchange.sendResponseHeaders(404, -1)
				else {
					val bytes = when (file.name) {
						"index.html" -> page(file.readText()).encodeToByteArray()
						"app.mjs" -> client(file.readText()).encodeToByteArray()
						else -> file.readBytes()
					}
					exchange.responseHeaders.add("Content-Type", CONTENT_TYPES[file.extension] ?: "application/octet-stream")
					exchange.sendResponseHeaders(200, bytes.size.toLong())
					exchange.responseBody.write(bytes)
				}
			}
		}
		server.start()
		try {
			return test("http://127.0.0.1:${server.address.port}/")
		} finally {
			server.stop(0)
		}
	}

	/** The raw and gzip sizes of a file of the site, 0 when the site has none. */
	fun sizes(name: String): Pair<Long, Int> {
		val file = dist.resolve(name)
		if (!file.exists()) return 0L to 0
		val compressed = ByteArrayOutputStream()
		object : GZIPOutputStream(compressed) {
			init {
				def.setLevel(Deflater.BEST_COMPRESSION)
			}
		}.use { it.write(Files.readAllBytes(file)) }
		return file.fileSize() to compressed.size()
	}

	companion object {
		private val CONTENT_TYPES = mapOf(
			"html" to "text/html; charset=utf-8", "css" to "text/css; charset=utf-8", "mjs" to "text/javascript; charset=utf-8", "map" to "application/json",
		)
		private val built = ConcurrentHashMap<String, Lazy<Site>>()

		/** Builds the example in [module] once per test run. */
		fun of(module: String): Site = built.computeIfAbsent(module) { lazy { quiet.read { build(module) } } }.value

		private fun build(module: String): Site {
			val toolchain = Toolchain(toolchainWrapper(project), project)
			val build = SiteBuild(project.resolve(module), project, toolchain, defaultToolchainCache().resolve(".m2.cache"))
			val result = build.run()
			build.destroy()
			check(result.ok) { "Building $module failed:\n${result.log}" }
			return Site(build.dist, result.millis)
		}
	}
}
