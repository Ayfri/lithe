package io.github.ayfri.lithe.devserver

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.ayfri.lithe.builder.Build
import io.github.ayfri.lithe.builder.BuildResult
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.name

/** Serves [DevServerOptions.roots] with the live reload client injected, rebuilds on changes and pushes the result to the open tabs. */
class DevServer(private val options: DevServerOptions, private val build: Build?) : AutoCloseable {
	private val hub = EventHub("${ProcessHandle.current().pid()}-${System.nanoTime()}")
	private val files = StaticFiles(options.roots)
	private val watcher = SourceWatcher(options.watch, options.debounce, ::onChange)
	/** The client gets the project directory as a JavaScript string, to link the files of a build log to an editor. */
	private val clientJs by lazy {
		val client = DevServer::class.java.getResourceAsStream("/client.js")!!.use { it.readBytes().decodeToString() }
		val project = options.projectDir.invariantSeparatorsPathString.replace("\\", "\\\\").replace("\"", "\\\"")
		client.replace("{{project}}", project).toByteArray()
	}

	/** The time of the last successful build, which tells how long the next one may take. */
	private var expected: Long? = null

	/** The first successful build starts from cold compilers and takes several times longer than the next ones, so it tells nothing. */
	private var warm = false
	private val executor = Executors.newVirtualThreadPerTaskExecutor()
	private lateinit var server: HttpServer

	/** Files under this directory are served straight from the source, so editing them needs no build. */
	private val sourceRoot = options.moduleDir?.resolve("resources")?.takeIf { it in options.roots }

	/** The toolchain does not process the `index.html` of a js/app module (measured on 0.15.0), so its script placeholder is replaced here. */
	private val scripts = options.moduleDir?.let { """<script type="module" src="/${it.fileName}.mjs"></script>""" }

	val port get() = server.address.port

	fun start() {
		/** The JDK server leaves Nagle on, which holds back small event frames. The property is read once, when the server is created. */
		System.setProperty("sun.net.httpserver.nodelay", "true")
		server = HttpServer.create(InetSocketAddress(options.host, options.port), 0)
		server.createContext("/", ::handle)
		server.executor = executor
		server.start()
	}

	/**
	 * Runs the first build while the server already answers. Tabs opened or reconnected meanwhile reload when it ends, and a failed build is shown in the
	 * browser. A successful one must have written the last root.
	 */
	fun initialBuild() {
		val build = build ?: return
		rebuild(build) ?: return
		options.roots.last().takeIf { !it.isDirectory() }?.let { error("Build succeeded but $it does not exist, pass --root") }
		hub.changed(SseEvent("reload", ""))
	}

	/** Blocks until [close]. */
	fun watch() = watcher.run()

	internal fun onChange(changed: Set<Path>) {
		val build = build ?: return hub.changed(changeEvent(changed))
		/**
		 * No build reads the tests of a module. What one writes is in the project's `build` folder, which is watched when the module is the project, and
		 * would start the next build without end.
		 */
		val output = options.projectDir.resolve("build")
		val relevant = changed.filterNotTo(LinkedHashSet()) { isTest(it) || it.startsWith(output) }
		if (relevant.isEmpty()) return
		/** An error stays up until a build passes, so edits that need no build still run one while it is showing. */
		if (!hub.failing && (sourceRoot != null && relevant.all { it.startsWith(sourceRoot) } || build.serve(relevant))) {
			return hub.changed(changeEvent(relevant))
		}
		val result = rebuild(build) ?: return
		hub.changed(changeEvent(result.served ?: relevant))
	}

	/** Whether [path] is in a `test`, `test@platform` or `testResources` folder of a watched directory. */
	private fun isTest(path: Path) = options.watch.any { dir ->
		val top = if (path.startsWith(dir)) dir.relativize(path).first().toString() else ""
		top == "test" || top.startsWith("test@") || top.startsWith("testResources")
	}

	/** Runs the build and prints how long it took, null when it failed. The tabs are told when it starts, and its failure. */
	private fun rebuild(build: Build): BuildResult? {
		hub.buildStarted(expected)
		val result = build.run()
		println("Build ${if (result.ok) "ok" else "failed"} in ${result.millis} ms")
		if (!result.ok) hub.buildFailed(result.log)
		else if (warm) expected = result.millis
		else warm = true
		return result.takeIf { it.ok }
	}

	override fun close() {
		server.stop(0)
		executor.shutdownNow()
		watcher.close()
		build?.destroy()
	}

	private fun handle(exchange: HttpExchange) = exchange.use {
		val path = exchange.requestURI.path
		when {
			!hostAllowed(exchange.requestHeaders.getFirst("Host"), options.host) -> reply(exchange, 403, "text/plain; charset=utf-8", "Forbidden".toByteArray())
			path == "/__lithe/events" -> hub.serve(exchange)
			path == "/__lithe/client.js" -> reply(exchange, 200, contentType("client.js"), clientJs)
			exchange.requestMethod != "GET" && exchange.requestMethod != "HEAD" -> {
				exchange.responseHeaders.set("Allow", "GET, HEAD")
				reply(exchange, 405, "text/plain; charset=utf-8", "Method not allowed".toByteArray())
			}
			else -> serveFile(exchange, path)
		}
	}

	private fun serveFile(exchange: HttpExchange, urlPath: String) {
		val found = files.resolve(urlPath)
		/**
		 * A page that a browser loads and that no file matches is a route of the app, a dot in it included, as the hosts answer it: the app shows the route.
		 * An asset isn't asked for as a page, so a missing one stays a 404.
		 */
		val route = "text/html" in exchange.requestHeaders.getFirst("Accept").orEmpty()
		val file = found ?: files.takeIf { route }?.resolve("/")
			?: return reply(exchange, 404, contentType("x.html"), injectClient(NOT_FOUND, hub.version).toByteArray())
		/** A directory URL without its trailing slash redirects, so the relative links of its page resolve against the directory. */
		if (found != null && !urlPath.endsWith("/") && !urlPath.endsWith(file.name, ignoreCase = true)) {
			val uri = exchange.requestURI
			exchange.responseHeaders.set("Location", uri.rawPath + "/" + uri.rawQuery?.let { "?$it" }.orEmpty())
			return reply(exchange, 301, "text/plain; charset=utf-8", ByteArray(0))
		}
		val type = contentType(file.name)
		if (type.startsWith("text/html")) {
			val html = Files.readAllBytes(file).decodeToString()
			reply(exchange, 200, type, injectClient(scripts?.let { html.replace("{{kotlin.scripts}}", it) } ?: html, hub.version).toByteArray())
		} else if (begin(exchange, 200, type, Files.size(file))) Files.copy(file, exchange.responseBody)
	}

	private fun reply(exchange: HttpExchange, status: Int, type: String, body: ByteArray) {
		if (begin(exchange, status, type, body.size.toLong())) exchange.responseBody.write(body)
	}

	/** Sends the headers, returns whether a body follows (HEAD gets none). */
	private fun begin(exchange: HttpExchange, status: Int, type: String, length: Long): Boolean {
		exchange.responseHeaders.set("Content-Type", type)
		exchange.responseHeaders.set("Cache-Control", "no-store")
		val head = exchange.requestMethod == "HEAD"
		exchange.sendResponseHeaders(status, if (head) -1 else length)
		return !head
	}

	private companion object {
		/** The path is not echoed, and the client is injected so a page opened while the first build fails still shows the error overlay. */
		const val NOT_FOUND = "<!doctype html><meta charset=\"utf-8\"><title>Not found</title><h1>Not found</h1>"
	}
}

/**
 * Rejects requests whose `Host` is not the bind address or a loopback name, so a web page cannot reach the server through DNS rebinding.
 * Any host is allowed when the server binds to a wildcard address, which exposes it to the network.
 */
internal fun hostAllowed(hostHeader: String?, bindHost: String): Boolean {
	val bind = bracketed(bindHost.lowercase())
	if (bind in setOf("0.0.0.0", "[::]", "[0:0:0:0:0:0:0:0]")) return true
	val host = hostHeader?.lowercase()?.let { if (it.startsWith("[")) it.substringBefore(']') + "]" else it.substringBefore(':') }
	return host in setOf("localhost", "127.0.0.1", "[::1]", bind)
}
