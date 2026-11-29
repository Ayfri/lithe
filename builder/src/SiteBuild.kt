package io.github.ayfri.lithe.builder

import io.github.ayfri.lithe.compiler.CompiledComponent
import io.github.ayfri.lithe.compiler.DevLiterals
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.SourceMap
import io.github.ayfri.lithe.compiler.compile
import io.github.ayfri.lithe.workspace.KotlinModule
import io.github.ayfri.lithe.workspace.LitheModules
import io.github.ayfri.lithe.workspace.filesUnder
import io.github.ayfri.lithe.workspace.loadModules
import java.io.DataOutputStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlin.concurrent.thread
import kotlin.io.path.createDirectories
import kotlin.io.path.createParentDirectories
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isRegularFile
import kotlin.io.path.outputStream
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.time.Duration

/** What the browser loads as it is, and static rendering never reads. */
private val ASSETS = setOf("avif", "css", "gif", "ico", "jpeg", "jpg", "otf", "png", "svg", "ttf", "webp", "woff", "woff2")

/**
 * Builds the static site of the app module [moduleDir] into [dist]: the root component `src/App.lithe` rendered into `resources/index.html`, the scoped
 * styles in `app.css` and the client that hydrates the page in `app.mjs`, unless nothing in the page can change. The other files of `resources` are copied
 * as they are.
 *
 * The components of every module are compiled to Kotlin, once for the JVM that renders the page and once for the browser. Without [comments], the HTML
 * comments of their markup are left out of the page. With [sourceMaps], the errors of the Kotlin compiler point at the `.lithe` files.
 *
 * A [release] build links and minifies the client into one file. A development one links one file per module, and keeps both compilers loaded to compile
 * only what changed in the next build, so it runs many times and ends with [destroy]. Its Kotlin reads the texts and attribute values of the markup from
 * [DevLiterals] tables, written in the page and given to the render, so an edit of them alone compiles nothing.
 *
 * With a [renderTimeout], a static render that doesn't end within it fails the build and the log tells where the render is. Without one, the build waits.
 */
class SiteBuild(
	moduleDir: Path,
	projectDir: Path,
	toolchain: Toolchain,
	mavenCache: Path,
	private val comments: Boolean = true,
	private val sourceMaps: Boolean = false,
	private val release: Boolean = true,
	renderTimeout: Duration? = null,
) : Build {
	private val modules = loadModules(moduleDir)
	private val app = modules.last()
	private val resources = app.dir.resolve("resources")
	private val work = projectDir.resolve("build/${if (release) "lithe" else "lithe-dev"}/${app.name}")
	private val project = projectDir.toAbsolutePath().normalize()

	/** The path of a source file in the build log, relative to the project directory, where editors and terminals open it. */
	private fun logPath(module: KotlinModule, source: String) =
		"${module.dir.toAbsolutePath().normalize().relativeTo(project).invariantSeparatorsPathString}/$source"

	val dist: Path = work.resolve("dist")

	private val server = KotlinJvmBuild(modules, toolchain, mavenCache, renderTimeout)
	private val client = KotlinJsBuild(modules, work.resolve("js"), toolchain, mavenCache, release, outputName = "app")

	/** The generated files of the components, by their path under [work]. */
	private val generatedComponents = HashMap<String, Generated>()

	override fun run(): BuildResult {
		var served: Set<Path>? = null
		val result = buildResult { build()?.also { served = it } != null }
		return result.copy(log = mapToSources(result.log, generatedComponents), served = served)
	}

	/** An asset of `resources` goes to [dist] as it is, so its edit needs no build. `app.css` is the one of the components. */
	override fun serve(changed: Set<Path>): Boolean {
		val assets = changed.all {
			it.startsWith(resources) && it != resources.resolve("app.css") && it.extension.lowercase() in ASSETS && it.isRegularFile()
		}
		if (!assets) return false
		try {
			for (file in changed) Files.copy(file, dist.resolve(file.relativeTo(resources)).createParentDirectories(), REPLACE_EXISTING)
		} catch (_: NoSuchFileException) {
			/** A file deleted after the check makes the batch build, which reports it. */
			return false
		}
		return true
	}

	override fun destroy() {
		server.close()
		client.close()
	}

	/** The files of [dist] the build changed, or null when it failed. */
	context(log: StringBuilder)
	private fun build(): Set<Path>? {
		val template = resources.resolve("index.html")
		check(template.exists()) { "$template is missing, it is the page the app is rendered into" }
		val html = template.readText()
		check(APP in html && "</head>" in html) { "$template needs a `$APP` placeholder and a `</head>` tag" }
		check(app.dir.resolve("src/App.lithe").exists()) { "${app.dir.resolve("src/App.lithe")} is missing, it is the root component of the page" }

		val generated = work.resolve("generated")
		var kotlinFunctions = emptySet<String>()
		val components = timed("compile lithe") {
			val project = LitheModules(modules)
			kotlinFunctions = project.kotlin.values.flatMapTo(HashSet(), ::functions)
			components(project)
		} ?: return null
		/** A page where nothing can change has no client, which also saves most of the build. */
		val static = isStatic(components, kotlinFunctions)
		val jvmSources = HashMap<KotlinModule, MutableList<Path>>()
		val jsSources = HashMap<KotlinModule, MutableList<Path>>()
		val written = HashSet<Path>()
		fun write(sources: MutableMap<KotlinModule, MutableList<Path>>, module: KotlinModule, path: String, code: String) {
			val file = generated.resolve(path)
			/** A file that holds the code already is left alone, so a development build only compiles the modules that changed. */
			if (!file.exists() || file.readText() != code) file.createParentDirectories().writeText(code)
			written.add(file)
			/** `add`, since a `Path` is an `Iterable<Path>` of its segments, which `+=` would add one by one. */
			sources.getOrPut(module, ::ArrayList).add(file)
		}
		generatedComponents.clear()
		for ((module, source, component) in components) {
			/** Not `<Name>.kt`, whose JVM class would clash with a Kotlin file of the same name next to the component. */
			val path = "${source.packageName.replace('.', '/')}/${source.componentName}.lithe.kt".removePrefix("/")
			fun generate(sources: MutableMap<KotlinModule, MutableList<Path>>, platform: String, code: String, map: SourceMap?) {
				val file = "$platform/${module.name}/$path"
				write(sources, module, file, code)
				if (map != null) generatedComponents["generated/$file"] = Generated(logPath(module, source.id), map)
			}
			generate(jvmSources, "jvm", component.jvm, component.jvmMap)
			generate(jsSources, "js", component.js, component.jsMap)
		}
		write(jvmSources, app, "jvm/LitheServer.kt", server(components))
		write(jsSources, app, "js/LitheClient.kt", clientMain())
		/** What a removed or renamed component left. */
		for (file in filesUnder(generated)) if (file !in written) Files.delete(file)

		val render = work.resolve("render").createDirectories()
		server.generated = jvmSources
		client.generated = jsSources
		/** The client builds while the JVM output compiles and renders the page, since neither needs the other. */
		var linked: Result<BuildResult>? = null
		val linker = if (static) null else thread { linked = runCatching(client::run) }
		val literals = components.mapNotNull { it.compiled.literals }
		val serverArguments = mutableListOf("$render", "$template")
		if (!release) serverArguments += "${render.resolve("literals.bin").also { writeTables(it, literals) }}"
		val rendered = try {
			server.run("LitheServerKt", *serverArguments.toTypedArray())
		} finally {
			linker?.join()
		}
		/** The client would repeat the errors of the code both platforms share. */
		if (!rendered) return null
		if (static) {
			log.appendLine("The page is static: nothing in it can change, so it ships no JavaScript.")
			return page(render, script = null)
		}
		val link = linked!!.getOrThrow()
		log.appendLine(link.log)
		return if (link.ok) page(render, client.output, literals) else null
	}

	private data class Component(val module: KotlinModule, val source: LitheSource, val compiled: CompiledComponent)

	/** Whether every component `App` renders, directly or not, is a `.lithe` one that needs no browser. */
	private fun isStatic(components: List<Component>, kotlinFunctions: Set<String>): Boolean {
		val named = components.groupBy { it.source.componentName }
		val pending = arrayListOf("App")
		val seen = HashSet<String>()
		while (pending.isNotEmpty()) {
			val name = pending.removeLast()
			if (!seen.add(name)) continue
			/** A name a Kotlin function also takes could call it instead. */
			if (name in kotlinFunctions) return false
			/** Two components of the name in different packages both have to be inert. */
			for (component in named[name] ?: return false) pending += component.compiled.inert ?: return false
		}
		return true
	}

	/** Compiles every `.lithe` file of the modules, on every core, or null with every error in the build log. */
	context(log: StringBuilder)
	private fun components(project: LitheModules): List<Component>? {
		val results = project.sources.parallelStream().map {
			it to compile(it.source, project.options(it.module, comments, sourceMaps, devLiterals = !release))
		}.toList()
		for ((entry, result) in results) for (diagnostic in result.diagnostics) log.appendLine(logPath(entry.module, "$diagnostic"))
		return results.mapNotNull { (entry, result) -> result.component?.let { Component(entry.module, entry.source, it) } }
			.takeIf { it.size == results.size }
	}

	/**
	 * The JVM entry point: writes the rendered app, its head elements, the template without the ones they replace and the stylesheet of every component,
	 * sorted by path, into the folder it is given. A development one reads the literal tables of its third argument first.
	 */
	private fun server(components: List<Component>): String {
		val styles = components.sortedBy { "${it.module.name}/${it.source.id}" }.mapNotNull { component ->
			component.compiled.stylesheet?.let { name -> listOf(component.source.packageName, name).filter { it.isNotEmpty() }.joinToString(".") }
		}
		val imports = listOfNotNull("io.github.ayfri.lithe.loadDevLiterals".takeIf { !release }, "io.github.ayfri.lithe.renderPage", "java.io.File")
		val load = if (release) "" else "\n|\tloadDevLiterals(args[2])"
		return """
			|${imports.joinToString("\n|") { "import $it" }}
			|
			|fun main(args: Array<String>) {$load
			|	val page = renderPage { App() }
			|	File(args[0], "app.html").writeText(page.body)
			|	File(args[0], "head.html").writeText(page.head)
			|	File(args[0], "template.html").writeText(page.removeReplaced(File(args[1]).readText()))
			|	File(args[0], "app.css").writeText(listOf<String>(${styles.joinToString()}).joinToString(""))
			|}
		""".trimMargin()
	}

	/** The JavaScript entry point, which hydrates the page. A development one reads the literal tables the page holds first. */
	private fun clientMain(): String {
		val load = if (release) "" else "\n|\tloadDevLiterals()"
		val imports = listOfNotNull("io.github.ayfri.lithe.hydrate", "io.github.ayfri.lithe.loadDevLiterals".takeIf { !release }, "web.dom.document")
		return """
			|${imports.joinToString("\n|") { "import $it" }}
			|
			|fun main() {$load
			|	hydrate(document.querySelector("#app")!!) { App() }
			|}
		""".trimMargin()
	}

	/**
	 * Writes [dist], [script] being the folder of the linked client, whose entry is `app.mjs`, null for a static page. Only the files that differ are
	 * written, so a page loading meanwhile finds every file and a style edit changes `app.css` alone. Returns those files, with [dist] itself when one
	 * left.
	 */
	private fun page(render: Path, script: Path?, literals: List<DevLiterals> = emptyList()): Set<Path> {
		val files = LinkedHashMap<Path, ByteArray>()
		for (file in filesUnder(resources)) files[dist.resolve(file.relativeTo(resources))] = file.readBytes()
		if (script != null) for (file in filesUnder(script)) if (file.extension == "mjs") files[dist.resolve(file.fileName)] = file.readBytes()
		val css = render.resolve("app.css").readBytes()
		if (css.isNotEmpty()) files[dist.resolve("app.css")] = css

		val links = (if (css.isEmpty()) "" else "<link rel=\"stylesheet\" href=\"app.css\">\n") +
			(if (script == null) "" else "<script type=\"module\" src=\"app.mjs\"></script>\n")
		val template = render.resolve("template.html").readText()
		val end = template.indexOf("</head>")
		/** The placeholder is only replaced after the head, whose elements can hold any text. */
		var body = template.substring(end).replace(APP, render.resolve("app.html").readText())
		if (literals.isNotEmpty()) {
			/** Past the app, which hydration walks, and out of the head, where a `<head>` block could take it for one of its scripts. */
			val last = body.lastIndexOf("</body>").takeIf { it >= 0 } ?: body.length
			body = body.substring(0, last) + "<script type=\"application/json\" id=\"lithe-literals\">${json(literals)}</script>\n" + body.substring(last)
		}
		files[dist.resolve("index.html")] = (template.substring(0, end) + render.resolve("head.html").readText() + links + body).encodeToByteArray()

		/** Compared as text, so a file renamed in another case is written anew on Windows. */
		val kept = files.keys.mapTo(HashSet(), Path::toString)
		val stale = filesUnder(dist).filter { it.toString() !in kept }
		/** A file the dev server is sending can survive on Windows. */
		for (file in stale) file.toFile().delete()
		val changed = files.filter { (file, bytes) -> !file.exists() || !file.readBytes().contentEquals(bytes) }
		for ((file, bytes) in changed) file.createParentDirectories().writeBytes(bytes)
		/** `plusElement`, since a `Path` is an `Iterable<Path>` of its segments, which `+` would add one by one. */
		return if (stale.isEmpty()) changed.keys else changed.keys.plusElement(dist)
	}

	private companion object {
		/** Where the template gets the rendered app, its parent is the element the client hydrates and has the id `app`. */
		const val APP = "{{lithe.app}}"
	}
}

/** The format `loadDevLiterals` reads on the JVM. */
private fun writeTables(file: Path, tables: List<DevLiterals>) = DataOutputStream(file.outputStream().buffered()).use { output ->
	fun string(value: String) {
		val bytes = value.encodeToByteArray()
		output.writeInt(bytes.size)
		output.write(bytes)
	}
	output.writeInt(tables.size)
	for (table in tables) {
		string(table.component)
		output.writeInt(table.jvm.size)
		table.jvm.forEach(::string)
	}
}

/** The tables of the browser as the JSON object `loadDevLiterals` reads, without a `<`, which could end the script element that holds it. */
private fun json(tables: List<DevLiterals>): String = tables.joinToString(",", "{", "}") { table ->
	"${jsonString(table.component)}:${table.js.joinToString(",", "[", "]", transform = ::jsonString)}"
}

private fun jsonString(value: String) = buildString {
	append('"')
	for (char in value) when {
		char == '"' || char == '\\' -> append('\\').append(char)
		char < ' ' || char == '<' -> append("\\u").append(char.code.toString(16).padStart(4, '0'))
		else -> append(char)
	}
	append('"')
}

private val FUNCTION = Regex("\\bfun\\s+(?:<[^>]*>\\s*)?(?:[\\w.]+\\.)?([A-Za-z_]\\w*)\\s*\\(")

/** The names of the functions a Kotlin file declares. */
private fun functions(code: String) = FUNCTION.findAll(code).map { it.groupValues[1] }.toList()
