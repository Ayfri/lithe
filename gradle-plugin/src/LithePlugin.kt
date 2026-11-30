package io.github.ayfri.lithe.gradle

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/**
 * The plugin `io.github.ayfri.lithe` of a Kotlin Multiplatform project that renders with Compose in the browser, a Kobweb site included: the task
 * `compileLithe` compiles the `.lithe` files of `src/jsMain/kotlin`, and `jsMain` compiles what it writes. The site still lists the Lithe libraries it
 * uses, `runtime-compose`, and `kobweb` in a Kobweb site.
 */
class LithePlugin : Plugin<Project> {
	override fun apply(project: Project) {
		val sources = project.layout.projectDirectory.dir("src/jsMain/kotlin")
		val compile = project.tasks.register("compileLithe", CompileLithe::class.java) { task ->
			task.description = "Compiles the .lithe files of jsMain to Kotlin."
			task.root.set(sources)
			task.sources.from(project.fileTree(sources) { it.include("**/*.lithe") })
			task.kotlinSources.from(listOf("jsMain", "commonMain").map { set -> project.fileTree("src/$set/kotlin") { it.include("**/*.kt") } })
			task.siteGroup.set(project.provider { project.group.toString() })
			task.kobweb.set(project.provider { project.pluginManager.hasPlugin("com.varabyte.kobweb.application") })
			task.module.set(project.name)
			task.kotlin.set(project.layout.buildDirectory.dir("generated/lithe/kotlin"))
			task.resources.set(project.layout.buildDirectory.dir("generated/lithe/resources"))
		}
		project.pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
			project.extensions.getByType(KotlinMultiplatformExtension::class.java).sourceSets.matching { it.name == "jsMain" }.configureEach { set ->
				set.kotlin.srcDir(compile.flatMap { it.kotlin })
				set.resources.srcDir(compile.flatMap { it.resources })
			}
		}
	}
}
