import com.varabyte.kobweb.gradle.application.util.configAsKobwebApplication
import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.compile
import io.github.ayfri.lithe.compiler.componentIndex
import io.github.ayfri.lithe.compiler.kobwebPage
import kotlinx.html.link

buildscript {
	repositories {
		mavenLocal {
			content { includeGroup("io.github.ayfri.lithe") }
		}
		mavenCentral()
	}
	dependencies {
		classpath(libs.lithe.compiler)
	}
}

plugins {
	alias(libs.plugins.kotlin.multiplatform)
	alias(libs.plugins.compose.compiler)
	alias(libs.plugins.kobweb.application)
}

/** Kobweb reads the pages of the package `<group>.pages`. */
group = "demo"
version = "1.0-SNAPSHOT"

/**
 * Compiles the `.lithe` files of [sources] to the Kotlin the browser runs, in [kotlin], and their scoped styles to `public/lithe.css` in [resources].
 * A file under [root] takes its package from its folders. Kobweb renders pages in a browser, so the Kotlin Lithe writes for static rendering is left out.
 * A file of the package `<group>.pages` is a page too: it gets the `@Page` function Kobweb finds, so its route is the one of its file name.
 */
abstract class CompileLithe : DefaultTask() {
	@get:InputFiles
	@get:PathSensitive(PathSensitivity.RELATIVE)
	abstract val sources: ConfigurableFileCollection

	/** Not `group`, which every task has. */
	@get:Input
	abstract val siteGroup: Property<String>

	@get:Internal
	abstract val root: DirectoryProperty

	@get:OutputDirectory
	abstract val kotlin: DirectoryProperty

	@get:OutputDirectory
	abstract val resources: DirectoryProperty

	@TaskAction
	fun compile() {
		val root = root.get().asFile
		val files = sources.files.sorted().map { LitheSource("src/${it.relativeTo(root).invariantSeparatorsPath}", it.readText()) }
		val options = CompileOptions(module = "site", components = componentIndex(files))
		val results = files.map { it to compile(it, options) }
		for ((_, result) in results) for (diagnostic in result.diagnostics) logger.warn("$diagnostic")
		if (results.any { it.second.component == null }) throw GradleException("The Lithe components have errors.")

		val kotlin = kotlin.get().asFile.also { it.deleteRecursively() }
		val styles = StringBuilder()
		for ((source, result) in results) {
			val component = result.component!!
			val folder = kotlin.resolve(source.packageName.replace('.', '/')).also { it.mkdirs() }
			folder.resolve("${source.componentName}.lithe.kt").writeText(component.js)
			kobwebPage(source, siteGroup.get())?.let { folder.resolve(it.fileName).writeText(it.code) }
			component.css?.let(styles::append)
		}
		resources.get().asFile.resolve("public").also { it.mkdirs() }.resolve("lithe.css").writeText("$styles")
	}
}

val compileLithe = tasks.register<CompileLithe>("compileLithe") {
	val folder = layout.projectDirectory.dir("src/jsMain/kotlin")
	root = folder
	siteGroup = project.group.toString()
	sources.from(folder.asFileTree.matching { include("**/*.lithe") })
	kotlin = layout.buildDirectory.dir("generated/lithe/kotlin")
	resources = layout.buildDirectory.dir("generated/lithe/resources")
}

kobweb {
	app {
		index {
			description = "A Kobweb site that mounts Lithe components."
			head.add { link(rel = "stylesheet", href = "/lithe.css") }
		}
	}
}

kotlin {
	configAsKobwebApplication("kobweb")

	sourceSets {
		jsMain {
			kotlin.srcDir(compileLithe.flatMap { it.kotlin })
			resources.srcDir(compileLithe.flatMap { it.resources })

			dependencies {
				implementation(libs.compose.runtime)
				implementation(libs.compose.html.core)
				implementation(libs.kobweb.core)
				implementation(libs.lithe.runtime)
				implementation(libs.lithe.runtime.compose)
			}
		}
	}
}
