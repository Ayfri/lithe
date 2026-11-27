package io.github.ayfri.lithe.builder

import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.CompiledComponent
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.SourceMap
import io.github.ayfri.lithe.compiler.StateDeclarations
import io.github.ayfri.lithe.compiler.compile
import io.github.ayfri.lithe.compiler.stateDeclarations
import java.nio.file.Files
import java.nio.file.Path
import kotlin.concurrent.thread
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.writeText

/**
 * Builds the static site of the app module [moduleDir] into [dist]: the root component `src/App.lithe` rendered into `resources/index.html`, the scoped
 * styles in `app.css` and the client that hydrates the page in `app.mjs`, unless nothing in the page can change. The other files of `resources` are copied
 * as they are.
 *
 * The components of every module are compiled to Kotlin, once for the JVM that renders the page and once for the browser. Without [comments], the HTML
 * comments of their markup are left out of the page. With [sourceMaps], the errors of the Kotlin compiler point at the `.lithe` files.
 */
class SiteBuild(
	moduleDir: Path,
	projectDir: Path,
	private val toolchain: Toolchain,
	private val mavenCache: Path,
	private val comments: Boolean = true,
	private val sourceMaps: Boolean = false,
) : Build {
	private val modules = loadModules(moduleDir)
	private val app = modules.last()
	private val work = projectDir.resolve("build/lithe/${app.name}")

	val dist: Path = work.resolve("dist")

	/** The generated files of the components, by their path under [work]. */
	private val generatedComponents = HashMap<String, Generated>()

	override fun run() = buildResult { build() }.let { it.copy(log = mapToSources(it.log, generatedComponents)) }

	context(_: StringBuilder)
	private fun build(): Boolean {
		val template = app.dir.resolve("resources/index.html")
		check(template.exists()) { "$template is missing, it is the page the app is rendered into" }
		val html = template.readText()
		check(APP in html && "</head>" in html) { "$template needs a `$APP` placeholder and a `</head>` tag" }
		check(app.dir.resolve("src/App.lithe").exists()) { "${app.dir.resolve("src/App.lithe")} is missing, it is the root component of the page" }

		val generated = work.resolve("generated")
		generated.toFile().deleteRecursively()
		val kotlin = modules.flatMap { it.sources("jvm") + it.sources("js") }.distinct().associateWith { it.readText() }
		val components = timed("compile lithe") { components(kotlin) } ?: return false
		/** A page where nothing can change has no client, which also saves most of the build. */
		val static = isStatic(components, kotlin.values.flatMapTo(HashSet(), ::functions))
		val jvmSources = HashMap<KotlinModule, MutableList<Path>>()
		val jsSources = HashMap<KotlinModule, MutableList<Path>>()
		fun write(sources: MutableMap<KotlinModule, MutableList<Path>>, module: KotlinModule, path: String, code: String) {
			val file = generated.resolve(path)
			file.parent.createDirectories()
			file.writeText(code)
			/** `add`, since a `Path` is an `Iterable<Path>` of its segments, which `+=` would add one by one. */
			sources.getOrPut(module, ::ArrayList).add(file)
		}
		for ((module, source, component) in components) {
			/** Not `<Name>.kt`, whose JVM class would clash with a Kotlin file of the same name next to the component. */
			val path = "${source.packageName.replace('.', '/')}/${source.componentName}.lithe.kt".removePrefix("/")
			fun generate(sources: MutableMap<KotlinModule, MutableList<Path>>, platform: String, code: String, map: SourceMap?) {
				val file = "$platform/${module.name}/$path"
				write(sources, module, file, code)
				if (map != null) generatedComponents["generated/$file"] = Generated("${module.dir.fileName}/${source.id}", map)
			}
			generate(jvmSources, "jvm", component.jvm, component.jvmMap)
			generate(jsSources, "js", component.js, component.jsMap)
		}
		write(jvmSources, app, "jvm/LitheServer.kt", server(components))
		write(jsSources, app, "js/LitheClient.kt", CLIENT)

		val render = work.resolve("render")
		render.createDirectories()
		val classpath = KotlinJvmBuild(modules, toolchain, mavenCache, jvmSources).use { it.classpath() } ?: return false
		if (static) {
			timed("render") { render(classpath, render, template) }
			contextOf<StringBuilder>().appendLine("The page is static: nothing in it can change, so it ships no JavaScript.")
			page(render, script = null)
			return true
		}

		/** The render is a process of its own, so it runs while this one compiles and links the client. */
		val messages = StringBuilder()
		var rendered: Result<Unit>? = null
		val renderer = thread { rendered = runCatching { context(messages) { timed("render") { render(classpath, render, template) } } } }
		val client = KotlinJsBuild(modules, work.resolve("js"), toolchain, mavenCache, release = true, outputName = "app", generated = jsSources)
		val link = client.use { it.run() }
		renderer.join()
		contextOf<StringBuilder>().append(messages).appendLine(link.log)
		rendered!!.getOrThrow()
		if (!link.ok) return false

		page(render, client.output)
		return true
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

	/** Compiles every `.lithe` file of the modules, or null with every error in the build log. [kotlin] is the code of every Kotlin file. */
	context(log: StringBuilder)
	private fun components(kotlin: Map<Path, String>): List<Component>? {
		val constants = modules.flatMap { it.sources("jvm") }.flatMap { constants(kotlin.getValue(it)) }.toSet()
		val states = kotlin.values.fold(StateDeclarations()) { found, code -> found + stateDeclarations(code) }
		var failed = false
		val components = modules.flatMap { module ->
			val options = CompileOptions(constants, module.name, states, comments, sourceMaps)
			val src = module.dir.resolve("src")
			files(src).filter { it.extension == "lithe" }.mapNotNull { file ->
				val path = "src/${file.relativeTo(src).invariantSeparatorsPathString}"
				val source = LitheSource(path, file.readText())
				val result = compile(source, options)
				for (diagnostic in result.diagnostics) log.appendLine("${module.dir.fileName}/$diagnostic")
				result.component?.let { Component(module, source, it) }.also { if (it == null) failed = true }
			}
		}
		return components.takeUnless { failed }
	}

	/**
	 * The JVM entry point: writes the rendered app, its head elements, the template without the ones they replace and the stylesheet of every component,
	 * sorted by path, into the folder it is given.
	 */
	private fun server(components: List<Component>): String {
		val styles = components.sortedBy { "${it.module.name}/${it.source.id}" }.mapNotNull { component ->
			component.compiled.stylesheet?.let { name -> listOf(component.source.packageName, name).filter { it.isNotEmpty() }.joinToString(".") }
		}
		return """
			import io.github.ayfri.lithe.renderPage
			import java.io.File

			fun main(args: Array<String>) {
				val page = renderPage { App() }
				File(args[0], "app.html").writeText(page.body)
				File(args[0], "head.html").writeText(page.head)
				File(args[0], "template.html").writeText(page.removeReplaced(File(args[1]).readText()))
				File(args[0], "app.css").writeText(listOf<String>(${styles.joinToString()}).joinToString(""))
			}
		""".trimIndent()
	}

	context(log: StringBuilder)
	private fun render(classpath: List<Path>, output: Path, template: Path) {
		val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
		val cp = classpath.joinToString(System.getProperty("path.separator"))
		val process = ProcessBuilder(java, "-Dfile.encoding=UTF-8", "-cp", cp, "LitheServerKt", "$output", "$template")
			.redirectErrorStream(true)
			.start()
		process.outputStream.close()
		val messages = process.inputReader(Charsets.UTF_8).readText()
		check(process.waitFor() == 0) { "Static rendering failed:\n$messages" }
		log.append(messages)
	}

	/** Writes [dist], [script] is the folder of the linked client, null for a static page. */
	private fun page(render: Path, script: Path?) {
		dist.toFile().deleteRecursively()
		dist.createDirectories()
		val resources = app.dir.resolve("resources")
		for (file in files(resources)) {
			val target = dist.resolve(file.relativeTo(resources))
			target.parent.createDirectories()
			Files.copy(file, target)
		}
		val css = render.resolve("app.css").readText()
		if (css.isNotEmpty()) dist.resolve("app.css").writeText(css)
		if (script != null) Files.copy(script.resolve("app.mjs"), dist.resolve("app.mjs"))

		val links = (if (css.isEmpty()) "" else "<link rel=\"stylesheet\" href=\"app.css\">\n") +
			(if (script == null) "" else "<script type=\"module\" src=\"app.mjs\"></script>\n")
		val template = render.resolve("template.html").readText()
		val end = template.indexOf("</head>")
		/** The placeholder is only replaced after the head, whose elements can hold any text. */
		val body = template.substring(end).replace(APP, render.resolve("app.html").readText())
		dist.resolve("index.html").writeText(template.substring(0, end) + render.resolve("head.html").readText() + links + body)
	}

	private companion object {
		/** Where the template gets the rendered app, its parent is the element the client hydrates and has the id `app`. */
		const val APP = "{{lithe.app}}"
		val CLIENT = """
			import io.github.ayfri.lithe.hydrate
			import web.dom.document

			fun main() {
				hydrate(document.querySelector("#app")!!) { App() }
			}
		""".trimIndent()
	}
}

private val CONSTANT = Regex("\\bconst\\s+val\\s+([A-Za-z_]\\w*)")

/** The names of the `const val` declarations of a Kotlin file. */
private fun constants(code: String) = CONSTANT.findAll(code).map { it.groupValues[1] }.toList()

private val FUNCTION = Regex("\\bfun\\s+(?:<[^>]*>\\s*)?(?:[\\w.]+\\.)?([A-Za-z_]\\w*)\\s*\\(")

/** The names of the functions a Kotlin file declares. */
private fun functions(code: String) = FUNCTION.findAll(code).map { it.groupValues[1] }.toList()

private fun files(dir: Path): List<Path> =
	if (dir.exists()) Files.walk(dir).use { files -> files.filter { Files.isRegularFile(it) }.sorted().toList() } else emptyList()
