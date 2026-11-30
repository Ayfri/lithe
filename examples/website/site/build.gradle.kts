import com.varabyte.kobweb.gradle.application.util.configAsKobwebApplication
import kotlinx.html.link
import kotlinx.html.script
import kotlinx.html.unsafe

plugins {
	alias(libs.plugins.kotlin.multiplatform)
	alias(libs.plugins.kotlin.serialization)
	alias(libs.plugins.compose.compiler)
	alias(libs.plugins.kobweb.application)
	alias(libs.plugins.kobwebx.markdown)
	/** Compiles the `.lithe` files of `jsMain`: a file of the package `website.pages` is a page, and a component without required props a composable. */
	alias(libs.plugins.lithe)
}

/** Kobweb reads the pages of the package `<group>.pages`. */
group = "website"
version = "1.0-SNAPSHOT"

/** The source of every component of `website.demos`, so a page shows the exact file next to the component it runs. */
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

kobweb {
	app {
		index {
			description = "Lithe: single-file components for Kotlin, rendered to HTML at build time and hydrated by a fine-grained runtime."
			faviconPath = "/favicon.svg"
			head.add {
				link(rel = "stylesheet", href = "/site.css")
				link(rel = "stylesheet", href = "/lithe.css")
				/** Applies the theme a visitor picked before the first paint, which a component would only do once the page runs. */
				script {
					unsafe {
						raw("""try { const theme = localStorage.getItem("theme"); if (theme) document.documentElement.dataset.theme = theme } catch {}""")
					}
				}
			}
		}
	}
	/** The documentation is `src/jsMain/resources/markdown/docs`, whose pages render the live components they name with `{{{ .components.docs.Name }}}`. */
	markdown {
		handlers {
			/** Code blocks go through the highlighting of the site, which knows `.lithe` files. */
			code.set { block ->
				val language = block.info.substringBefore(' ').ifBlank { "text" }
				"website.components.CodeBlock(\"$language\", \"\"\"${block.literal.escapeTripleQuotedText()}\"\"\")"
			}
			/** The anchors GitHub gives the headings, so a link written for one works on the other: `## Window, document and body` is `#window-document-and-body`. */
			idGenerator.set { text ->
				text.lowercase().filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }.replace(' ', '-')
			}
		}
	}
}

kotlin {
	/** The server holds the API routes: the compiler of the playground, the search and the figures of the performance page. */
	configAsKobwebApplication("website", includeServer = true)

	sourceSets {
		commonMain.dependencies {
			implementation(libs.kotlinx.serialization.json)
		}
		jsMain {
			kotlin.srcDir(demoSources)
			dependencies {
				implementation(libs.compose.runtime)
				implementation(libs.compose.html.core)
				implementation(libs.kobweb.core)
				implementation(libs.kobwebx.markdown)
				implementation(libs.lithe.kobweb)
				implementation(libs.lithe.runtime.compose)
			}
		}
		jvmMain {
			/** The documentation, which the server searches and reads the figures of the performance page from, as `/docs/<path>.md`. */
			resources.srcDir("src/jsMain/resources/markdown")
			dependencies {
				implementation(libs.kobweb.api)
				implementation(libs.lithe.compiler)
			}
		}
	}
}
