package io.github.ayfri.lithe.builder

import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.CompiledComponent
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.compile
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.writeText

/**
 * Builds the static site of the app module [moduleDir] into [dist]: the root component `src/App.lithe` rendered into `resources/index.html`, the scoped
 * styles in `app.css` and the client that hydrates the page in `app.mjs`. The other files of `resources` are copied as they are.
 *
 * The components of every module are compiled to Kotlin, once for the JVM that renders the page and once for the browser.
 */
class SiteBuild(
	moduleDir: Path,
	projectDir: Path,
	private val toolchain: Toolchain,
	private val mavenCache: Path,
) : Build {
	private val modules = loadModules(moduleDir)
	private val app = modules.last()
	private val work = projectDir.resolve("build/lithe/${app.name}")

	val dist: Path = work.resolve("dist")

	override fun run() = buildResult { build() }

	context(_: StringBuilder)
	private fun build(): Boolean {
		val template = app.dir.resolve("resources/index.html")
		check(template.exists()) { "$template is missing, it is the page the app is rendered into" }
		val html = template.readText()
		check(APP in html && "</head>" in html) { "$template needs a `$APP` placeholder and a `</head>` tag" }
		check(app.dir.resolve("src/App.lithe").exists()) { "${app.dir.resolve("src/App.lithe")} is missing, it is the root component of the page" }

		val generated = work.resolve("generated")
		generated.toFile().deleteRecursively()
		val components = timed("compile lithe") { components() } ?: return false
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
			write(jvmSources, module, "jvm/${module.name}/$path", component.jvm)
			write(jsSources, module, "js/${module.name}/$path", component.js)
		}
		write(jvmSources, app, "jvm/LitheServer.kt", server(components))
		write(jsSources, app, "js/LitheClient.kt", CLIENT)

		val render = work.resolve("render")
		render.createDirectories()
		KotlinJvmBuild(modules, work.resolve("jvm"), toolchain, mavenCache, jvmSources).use { jvm ->
			val classpath = jvm.classpath() ?: return false
			timed("render") { render(classpath, render) }
		}

		val js = work.resolve("js")
		js.toFile().deleteRecursively()
		val client = KotlinJsBuild(modules, js, toolchain, mavenCache, release = true, outputName = "app", generated = jsSources)
		val link = client.use { it.run() }
		contextOf<StringBuilder>().appendLine(link.log)
		if (!link.ok) return false

		page(html, render, client.output)
		return true
	}

	private data class Component(val module: KotlinModule, val source: LitheSource, val compiled: CompiledComponent)

	/** Compiles every `.lithe` file of the modules, or null with every error in the build log. */
	context(log: StringBuilder)
	private fun components(): List<Component>? {
		val constants = modules.flatMap { it.sources("jvm") }.flatMap { constants(it.readText()) }.toSet()
		var failed = false
		val components = modules.flatMap { module ->
			val options = CompileOptions(constants, module.name)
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

	/** The JVM entry point: writes the rendered app and the stylesheet of every component, sorted by path, into the folder it is given. */
	private fun server(components: List<Component>): String {
		val styles = components.sortedBy { "${it.module.name}/${it.source.id}" }.mapNotNull { component ->
			component.compiled.stylesheet?.let { name -> listOf(component.source.packageName, name).filter { it.isNotEmpty() }.joinToString(".") }
		}
		return """
			import io.github.ayfri.lithe.renderToString
			import java.io.File

			fun main(args: Array<String>) {
				File(args[0], "app.html").writeText(renderToString { App() })
				File(args[0], "app.css").writeText(listOf<String>(${styles.joinToString()}).joinToString(""))
			}
		""".trimIndent()
	}

	context(log: StringBuilder)
	private fun render(classpath: List<Path>, output: Path) {
		val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
		val process = ProcessBuilder(java, "-Dfile.encoding=UTF-8", "-cp", classpath.joinToString(System.getProperty("path.separator")), "LitheServerKt", "$output")
			.redirectErrorStream(true)
			.start()
		process.outputStream.close()
		val messages = process.inputReader(Charsets.UTF_8).readText()
		check(process.waitFor() == 0) { "Static rendering failed:\n$messages" }
		log.append(messages)
	}

	private fun page(template: String, render: Path, script: Path) {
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
		script.toFile().walk().filter { it.isFile && it.extension in setOf("mjs", "map") }.forEach { it.copyTo(dist.resolve(it.name).toFile()) }

		val links = (if (css.isEmpty()) "" else "<link rel=\"stylesheet\" href=\"app.css\">\n") + "<script type=\"module\" src=\"app.mjs\"></script>\n"
		val head = template.indexOf("</head>")
		val page = template.substring(0, head) + links + template.substring(head)
		dist.resolve("index.html").writeText(page.replace(APP, render.resolve("app.html").readText()))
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

private fun files(dir: Path): List<Path> =
	if (dir.exists()) Files.walk(dir).use { files -> files.filter { Files.isRegularFile(it) }.sorted().toList() } else emptyList()
