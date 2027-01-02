import com.varabyte.kobweb.gradle.application.util.configAsKobwebApplication
import kotlinx.html.LinkAs
import kotlinx.html.link
import kotlinx.html.meta
import kotlinx.html.script
import kotlinx.html.unsafe
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrLink
import org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsEnvSpec
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

plugins {
	alias(libs.plugins.kotlin.multiplatform)
	alias(libs.plugins.kotlin.serialization)
	alias(libs.plugins.compose.compiler)
	alias(libs.plugins.kobweb.application)
	alias(libs.plugins.kobwebx.markdown)
	/** Compiles the `.lithe` files of `jsMain`: a file of the package `website.pages` is a page, and a component without required props a composable. */
	alias(litheLibs.plugins.lithe)
}

/** Kobweb reads the pages of the package `<group>.pages`. */
group = "website"
version = "1.0-SNAPSHOT"

/**
 * The source of every component of `website.demos`, so a page shows the exact file next to the component it runs. Common code: the build of the site
 * compiles the presets of the playground, which are some of them, on the JVM.
 */
val demoSources = tasks.register("demoSources") {
	val sources = layout.projectDirectory.dir("src/jsMain/kotlin/website/demos").asFileTree.matching { include("*.lithe") }
	val output = layout.buildDirectory.dir("generated/demoSources/kotlin")
	inputs.files(sources)
	outputs.dir(output)
	doLast {
		val entries = sources.files.sortedBy { it.name }.joinToString("\n") { file ->
			val text = file.readText().replace("\r\n", "\n")
				.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$").replace("\n", "\\n").replace("\t", "\\t")
			"\t\"${file.nameWithoutExtension}\" to \"$text\","
		}
		output.get().file("website/demos/DemoSources.kt").asFile.apply { parentFile.mkdirs() }.writeText(
			"package website.demos\n\n/** The `.lithe` file of each demo component, by name. */\nval demoSources: Map<String, String> = mapOf(\n$entries\n)\n",
		)
	}
}

/** `LITHE_VERSION`, which the home page shows: the version the documentation gives, see [docsSource]. */
val versionSource = tasks.register("versionSource") {
	val output = layout.buildDirectory.dir("generated/versionSource/kotlin")
	val version = litheLibs.versions.lithe.get()
	inputs.property("version", version)
	outputs.dir(output)
	doLast {
		output.get().file("website/pages/Version.kt").asFile.apply { parentFile.mkdirs() }.writeText("package website.pages\n\nconst val LITHE_VERSION = \"$version\"\n")
	}
}

/**
 * The documentation with `{{lithe.version}}` replaced by the version of Lithe the site builds with, the one `kotlin.module-template.yaml` publishes, so a
 * release changes no page. Kobweb, the raw Markdown of each page and the server all read this copy, which holds `docs/`.
 */
val docsSource = tasks.register("docsSource") {
	val sources = layout.projectDirectory.dir("src/jsMain/resources/markdown").asFileTree
	val output = layout.buildDirectory.dir("generated/docsSource")
	val version = litheLibs.versions.lithe.get()
	inputs.files(sources)
	inputs.property("version", version)
	outputs.dir(output)
	doLast {
		val target = output.get().asFile.apply { deleteRecursively() }
		sources.visit {
			if (!isDirectory) target.resolve(relativePath.pathString).apply { parentFile.mkdirs() }.writeText(file.readText().replace("{{lithe.version}}", version))
		}
	}
}

/**
 * Each page of the documentation as raw Markdown at `/docs/<route>.md`, which a page links to as its Markdown alternate and its "Copy as Markdown" button
 * fetches. A file of `public/` and not an API route, so the static export serves it without a server. The files take the kebab case Kobweb gives the
 * routes (`controlFlow.md` is `/docs/control-flow.md`). A line that is only a component embed is dropped, since `{{{ .demos.Name }}}` means nothing outside
 * the site, except in a code block, where it is an example.
 */
val docsMarkdown = tasks.register("docsMarkdown") {
	val docs = layout.buildDirectory.dir("generated/docsSource/docs")
	val output = layout.buildDirectory.dir("generated/docsMarkdown/resources")
	inputs.files(docsSource)
	outputs.dir(output)
	doLast {
		val docs = docs.get()
		val sources = docs.asFileTree.matching { include("**/*.md") }
		val embed = Regex("""\s*\{\{\{ \.[\w.]+ \}\}\}\s*""")
		val camelHumps = Regex("([a-z0-9])([A-Z])")
		val target = output.get().asFile.resolve("public/docs").apply { deleteRecursively() }
		for (file in sources.files) {
			var fenced = false
			val lines = file.readLines().filter { line ->
				if (line.trimStart().startsWith("```")) fenced = !fenced
				fenced || !embed.matches(line)
			}
			val route = file.relativeTo(docs.asFile).invariantSeparatorsPath.replace(camelHumps, "\$1-\$2").lowercase()
			target.resolve(route).apply { parentFile.mkdirs() }.writeText(lines.joinToString("\n", postfix = "\n"))
		}
	}
}

/**
 * What the site reads from its documentation and its examples as files of `public/`, written by `DocsIndex` of the server code: `docs.json`, which the
 * search reads in the browser, `api/figures` and `api/tips`, the answers of the routes of the same names, and `generated/<name>.json`, what the compiler
 * writes for each preset of the playground. With them the exported site needs no server for any page but the compile of an edited file.
 */
val docsIndex = tasks.register<JavaExec>("docsIndex") {
	val jvm = kotlin.jvm().compilations.getByName("main")
	val output = layout.buildDirectory.dir("generated/docsIndex/resources")
	classpath(jvm.output.allOutputs, jvm.runtimeDependencyFiles)
	mainClass = "website.api.DocsIndexKt"
	outputs.dir(output)
	argumentProviders += CommandLineArgumentProvider { listOf(output.get().dir("public").asFile.path) }
}

/**
 * The Kotlin compiler the playground runs on the server, loaded in a class loader of its own: the Kobweb server ships another Kotlin standard library,
 * and the jars of the compiler weigh 67 MB, which the API jar of the site would otherwise hold.
 */
val playgroundCompiler = configurations.create("playgroundCompiler") {
	isCanBeConsumed = false
}

/** The klibs a component of the playground compiles and links against: the Lithe runtime and what it depends on, for the browser. */
val playgroundKlibs = configurations.create("playgroundKlibs") {
	isCanBeConsumed = false
	attributes {
		attribute(KotlinPlatformType.attribute, KotlinPlatformType.js)
		attribute(Usage.USAGE_ATTRIBUTE, objects.named("kotlin-runtime"))
		attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
	}
}

dependencies {
	playgroundCompiler(libs.kotlin.build.tools.impl)
	playgroundKlibs(litheLibs.runtime)
}

/** `build/playground`, which the server reads from its working directory, the site folder under `kobweb run`. */
val playgroundFiles = tasks.register<Sync>("playgroundFiles") {
	group = "website"
	description = "Copies the compiler and the klibs the playground builds with, where the server reads them."
	into(layout.buildDirectory.dir("playground"))
	into("compiler") { from(playgroundCompiler) }
	into("klibs") { from(playgroundKlibs) }
}

kobweb {
	app {
		/**
		 * The server the playground compiles on, `https://api.example.com` for a site served as files: `-Plithe.playgroundApiUrl=...` at export. Empty, the
		 * playground asks the server of the site itself, which is the one of `kobweb run`.
		 */
		globals.set(mapOf("playgroundApiUrl" to (findProperty("lithe.playgroundApiUrl") as String? ?: "")))
		index {
			description = "Lithe: single-file components for Kotlin, rendered to HTML at build time and hydrated by a fine-grained runtime."
			faviconPath = "/favicon.svg"
			/** The exported pages paint without the script, which runs once the page is parsed instead of blocking it. */
			scriptAttributes.put("defer", "")
			/**
			 * Where the site is published, for the absolute addresses that link previews need. A local value: the configuration cache stores the head
			 * block, and a property of the build script would make it capture the whole script, which it can't store.
			 */
			val siteUrl = "https://lithe.ayfri.com"
			head.add {
				/** The text font loads with the stylesheet instead of after it, so the first paint already uses it. */
				link("/fonts/geist.woff2", "preload", type = "font/woff2", htmlAs = LinkAs.font) { attributes["crossorigin"] = "" }
				link(rel = "stylesheet", href = "/site.css")
				link(rel = "stylesheet", href = "/lithe.css")
				meta(name = "theme-color", content = "#0b0c0d")
				/** What a shared link shows: crawlers need the absolute address of the image. */
				meta { attributes["property"] = "og:site_name"; content = "Lithe" }
				meta { attributes["property"] = "og:type"; content = "website" }
				meta { attributes["property"] = "og:image"; content = "$siteUrl/og.png" }
				meta { attributes["property"] = "og:image:width"; content = "1200" }
				meta { attributes["property"] = "og:image:height"; content = "630" }
				meta { attributes["property"] = "og:image:alt"; content = "Lithe: write the HTML, keep the Kotlin right next to it." }
				meta(name = "twitter:card", content = "summary_large_image")
				meta(name = "twitter:image", content = "$siteUrl/og.png")
				meta(name = "twitter:image:alt", content = "Lithe: write the HTML, keep the Kotlin right next to it.")
				/** The site and the library for search engines, the same on every page. */
				script(type = "application/ld+json") {
					unsafe {
						raw(
							"""{"@context":"https://schema.org","@graph":[""" +
								"""{"@type":"WebSite","name":"Lithe","url":"$siteUrl"},""" +
								"""{"@type":"SoftwareSourceCode","name":"Lithe","url":"$siteUrl","codeRepository":"https://github.com/Ayfri/lithe",""" +
								""""description":"Single-file components for Kotlin, rendered to HTML at build time and hydrated by a fine-grained runtime.",""" +
								""""programmingLanguage":"Kotlin","license":"https://www.apache.org/licenses/LICENSE-2.0",""" +
								""""author":{"@type":"Person","name":"Ayfri","url":"https://ayfri.com"}}]}""",
						)
					}
				}
				/** Google Tag Manager, the container `GTM-5T2ZFFLL`, loaded without blocking the page: `gtm.start` makes it fire its page view tags. */
					script {
						unsafe {
							raw("""window.dataLayer = window.dataLayer || []; window.dataLayer.push({ "gtm.start": Date.now(), event: "gtm.js" })""")
						}
					}
					script(src = "https://www.googletagmanager.com/gtm.js?id=GTM-5T2ZFFLL") { async = true }
					/** Applies the theme a visitor picked before the first paint, which a component would only do once the page runs. */
				script {
					unsafe {
						raw("""try { const theme = localStorage.getItem("theme"); if (theme) document.documentElement.dataset.theme = theme } catch {}""")
					}
				}
			}
		}
		export {
			includeSourceMap = false
		}
	}
	/** The documentation is `src/jsMain/resources/markdown/docs`, whose pages render the live components they name with `{{{ .components.docs.Name }}}`. */
	markdown {
		/** The pages come from the copy of `docsSource`, whose versions are written. The default source, `src/jsMain/resources/<markdownPath>`, is left empty. */
		addSource(docsSource)
		markdownPath = "docs-source"
		handlers {
			/** Code blocks go through the highlighting of the site, which knows `.lithe` files. A file name after the language, ```` ```json vercel.json ````, labels the block. */
			code.set { block ->
				val language = block.info.substringBefore(' ').ifBlank { "text" }
				val label = block.info.substringAfter(' ', "").trim().takeIf { it.isNotEmpty() }?.let { ", \"$it\"" }.orEmpty()
				"website.components.CodeBlock(\"$language\", \"\"\"${block.literal.escapeTripleQuotedText()}\"\"\"$label)"
			}
			/** The anchors GitHub gives the headings, so a link written for one works on the other: `## Window, document and body` is `#window-document-and-body`. */
			/** A table cell that holds only the name of a framework the figures compare gets its mark, like the charts of the performance page. */
			for ((handler, tag) in listOf(th to "Th", td to "Td")) handler.set { cell ->
				val align = cell.alignment?.let { "(attrs = { style { property(\"text-align\", \"${it.name.lowercase()}\") } })" }.orEmpty()
				val name = (cell.firstChild as? org.commonmark.node.Text)?.takeIf { it.next == null }?.literal?.trim()
				if (name in setOf("Lithe", "Svelte", "Solid", "Compose", "Compose HTML")) {
					childrenOverride = emptyList()
					"org.jetbrains.compose.web.dom.$tag$align { website.components.FrameworkLabel(\"$name\") }"
				} else "org.jetbrains.compose.web.dom.$tag$align"
			}
			/** A heading that names a tool gets its mark before its text, like the sidebar: `## Ktor`, `### Vercel`. */
			val plainHeading = heading.get()
			val marks = mapOf(
				"Ktor" to "ktor", "Kobweb" to "kobweb", "Compose" to "compose", "Vercel" to "vercel", "Cloudflare Workers" to "cloudflare",
				"Netlify" to "netlify", "GitHub Pages" to "github", "Your own server" to "nginx",
			)
			heading.set { node ->
				val tag = plainHeading(this, node)
				val text = (node.firstChild as? org.commonmark.node.Text)?.takeIf { it.next == null }?.literal?.trim()
				val mark = marks[text] ?: return@set tag
				childrenOverride = emptyList()
				"$tag { website.components.BrandMark(\"$mark\"); org.jetbrains.compose.web.dom.Text(\"$text\") }"
			}
			idGenerator.set { text ->
				text.lowercase().filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }.replace(' ', '-')
			}
		}
	}
}

kotlin {
	/**
	 * The server holds the API routes: the compiler of the playground, and the figures and tips, which `docsIndex` also writes as files. Only the playground
	 * needs a server once the site is exported.
	 */
	configAsKobwebApplication("website", includeServer = true)

	js {
		compilerOptions {
			target = "es2020"
		}
		useEsModules()
	}

	sourceSets {
		commonMain {
			kotlin.srcDir(demoSources)
			dependencies {
				implementation(libs.kotlinx.serialization.json)
			}
		}
		jsMain {
			kotlin.srcDir(versionSource)
			resources.srcDir(docsMarkdown)
			resources.srcDir(docsIndex)
			dependencies {
				implementation(libs.compose.runtime)
				implementation(libs.compose.html.core)
				implementation(libs.kobweb.core)
				implementation(libs.kobwebx.markdown)
				implementation(litheLibs.kobweb)
				implementation(litheLibs.runtimeCompose)
				/** esbuild bundles the site script in place of webpack, at build time only. */
				npmDev("esbuild", libs.versions.esbuild.get())
			}
		}
		jvmMain {
			/** The documentation, which the server searches and reads the figures of the performance page from, as `/docs/<path>.md`. */
			resources.srcDir(docsSource)
			dependencies {
				implementation(libs.kobweb.api)
				implementation(libs.kotlin.build.tools.api)
				implementation(litheLibs.compiler)
			}
		}
	}
}

tasks.named("jvmJar") {
	dependsOn(playgroundFiles)
}

/**
 * Packing a compiled output into a local cache entry costs more than its incremental compile, and a compile restored from the cache has lost its
 * incremental state, so the edit after an undo would compile the whole module again. CI keeps caching them, its build cache is restored between runs.
 */
if (!providers.environmentVariable("CI").isPresent) {
	tasks.withType<KotlinCompilationTask<*>>().configureEach {
		outputs.cacheIf("CI only") { false }
	}
}

/**
 * The exported HTML is complete and its links work alone, so the script, 2.4 MB, loads once the page is painted. Loaded with it, it delays the largest
 * paint of a slow phone from 0.9 to 6.1 s (Lighthouse, mobile). The server of Kobweb keeps the plain tag, which the export runs to render the pages.
 */
tasks.named("kobwebExport") {
	val pages = layout.projectDirectory.dir(".kobweb/site").asFileTree.matching { include("**/*.html") }
	doLast {
		val tag = """<script defer src="/website.js"></script>"""
		val late = """<script>new PerformanceObserver((_, paint) => { paint.disconnect(); const script = document.createElement("script"); """ +
			"""script.src = "/website.js"; document.body.append(script) }).observe({ type: "paint", buffered: true })</script>"""
		for (page in pages) {
			val html = page.readText()
			check(tag in html) { "$page has no $tag" }
			page.writeText(html.replace(tag, late))
		}
	}
}

/** esbuild bundles the modules the Kotlin compiler links in place of webpack, its source maps point at the Kotlin files. */
mapOf(
	"Development" to listOf("--sourcemap=linked"),
	"Production" to listOf("--legal-comments=none", "--minify", "--target=es2020"),
).forEach { (mode, options) ->
	val bundle = tasks.register<Exec>("bundle${mode}Site") {
		group = "website"
		description = "Bundles the ${mode.lowercase()} site script with esbuild, where `.kobweb/conf.yaml` reads it."

		val linked = tasks.named<KotlinJsIrLink>("compile${mode}ExecutableKotlinJs").flatMap { it.destinationDirectory }
		val nodeModules = rootProject.layout.buildDirectory.dir("js/node_modules").get()
		val script = layout.buildDirectory.file("site-bundle/${mode.lowercase()}/website.js")

		dependsOn(rootProject.tasks.named("kotlinNpmInstall"))
		inputs.dir(linked).withPropertyName("linked")
		inputs.property("esbuildVersion", libs.versions.esbuild.get())
		outputs.dir(script.map { it.asFile.parentFile }).withPropertyName("bundle")

		executable(rootProject.extensions.getByType<NodeJsEnvSpec>().executable.get())
		args(nodeModules.file("esbuild/bin/esbuild").asFile.path, "--bundle", "--format=iife", "--log-level=warning")
		args(options)
		argumentProviders += CommandLineArgumentProvider {
			listOf(linked.get().file("website.mjs").asFile.path, "--outfile=${script.get().asFile.path}")
		}
	}

	/**
	 * Kobweb's start and export tasks depend on the webpack task by name: it stays as an empty shell that pulls the bundle in, and the copy of the linked
	 * modules into the npm workspace, made for webpack alone, is skipped with it.
	 */
	tasks.named("js${mode}ExecutableCompileSync") {
		enabled = false
	}
	tasks.named("jsBrowser${mode}Webpack") {
		enabled = false
		dependsOn(bundle)
	}
}
