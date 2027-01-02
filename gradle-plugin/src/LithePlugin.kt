package io.github.ayfri.lithe.gradle

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.jetbrains.kotlin.gradle.dsl.JsModuleKind
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.targets.js.dsl.KotlinJsBinaryMode
import org.jetbrains.kotlin.gradle.targets.js.ir.Executable
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrTarget

/**
 * The plugin `io.github.ayfri.lithe` of a Kotlin Multiplatform project. In a project that renders with Compose in the browser, a Kobweb site included,
 * the task `compileLithe` compiles the `.lithe` files of `src/jsMain/kotlin`, and `jsMain` compiles what it writes. The site still lists the Lithe
 * libraries it uses, `runtime-compose`, and `kobweb` in a Kobweb site.
 *
 * A project with a `jvm` target that isn't a Kobweb site renders its pages on a server, see [server].
 */
class LithePlugin : Plugin<Project> {
	override fun apply(project: Project) {
		val extension = project.extensions.create("lithe", LitheExtension::class.java)
		val sources = project.layout.projectDirectory.dir("src/jsMain/kotlin")
		val compile = project.tasks.register("compileLithe", CompileLithe::class.java) { task ->
			task.description = "Compiles the .lithe files of jsMain to Kotlin."
			task.root.set(sources)
			task.suppressed.set(extension.suppressed)
			task.suppressedFile.set(project.layout.buildDirectory.file("generated/lithe/suppressed.txt"))
			task.editorConfigs.from(generateSequence(project.projectDir) { it.parentFile }.map { it.resolve(".editorconfig") }.toList())
			task.sources.from(project.fileTree(sources) { it.include("**/*.lithe") })
			task.kotlinSources.from(listOf("jsMain", "commonMain").map { set -> project.fileTree("src/$set/kotlin") { it.include("**/*.kt") } })
			task.siteGroup.set(project.provider { project.group.toString() })
			task.kobweb.set(project.provider { project.pluginManager.hasPlugin(KOBWEB) })
			task.module.set(project.name)
			task.kotlin.set(project.layout.buildDirectory.dir("generated/lithe/kotlin"))
			task.resources.set(project.layout.buildDirectory.dir("generated/lithe/resources"))
		}
		project.pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
			val kotlin = project.extensions.getByType(KotlinMultiplatformExtension::class.java)
			kotlin.sourceSets.matching { it.name == "jsMain" }.configureEach { set ->
				set.kotlin.srcDir(compile.flatMap { it.kotlin })
				set.resources.srcDir(compile.flatMap { it.resources })
			}
			/** Once the build script ran, since a Kobweb site declares its `jvm` target there too, and the js target's binaries are only known then. */
			project.afterEvaluate {
				if (!project.pluginManager.hasPlugin(KOBWEB) && kotlin.targets.any { it.platformType == KotlinPlatformType.jvm }) server(project, kotlin)
			}
		}
	}

	/**
	 * Compiles the `.lithe` files of the Kotlin source folders of `commonMain` for the JVM, which renders the pages on each request, and for the browser,
	 * which hydrates their islands (`compileLitheServer`), then bundles the production link of the `js` target into the resources of `jvmMain` (`bundleLitheClient`),
	 * or its development link in Ktor's development mode. The production link takes the flags of a site build: ES2020 without polyfills, which every
	 * Baseline browser runs, short member names and inlined lambdas.
	 */
	private fun server(project: Project, kotlin: KotlinMultiplatformExtension) {
		/** The Gradle property of Ktor's development mode, `-Pio.ktor.development`: the client comes from the development link, which builds faster. */
		val development = project.providers.gradleProperty("io.ktor.development").map { it != "false" }.getOrElse(false)
		val generated = project.layout.buildDirectory.dir("generated/lithe/server")
		/** The Kotlin source folders of [sets], `src/<set>/kotlin` and the ones the build script adds, without the ones this plugin writes. */
		fun folders(vararg sets: String) = project.provider {
			val written = project.layout.buildDirectory.dir("generated/lithe").get().asFile
			sets.flatMap { set -> kotlin.sourceSets.findByName(set)?.kotlin?.srcDirs.orEmpty() }.filterNot { it.startsWith(written) }
		}
		fun files(pattern: String, vararg sets: String) = project.files(folders(*sets).map { dirs -> dirs.map { dir -> project.fileTree(dir) { it.include(pattern) } } })
		val compile = project.tasks.register("compileLitheServer", CompileLitheServer::class.java) { task ->
			task.description = "Compiles the .lithe files of commonMain to the Kotlin of the server and of the browser."
			task.roots.from(folders("commonMain"))
			task.suppressed.set(project.extensions.getByType(LitheExtension::class.java).suppressed)
			task.suppressedFile.set(generated.map { it.file("suppressed.txt") })
			task.editorConfigs.from(generateSequence(project.projectDir) { it.parentFile }.map { it.resolve(".editorconfig") }.toList())
			task.sources.from(files("**/*.lithe", "commonMain"))
			task.kotlinSources.from(files("**/*.kt", "commonMain", "jvmMain", "jsMain"))
			task.jvmKotlinSources.from(files("**/*.kt", "commonMain", "jvmMain"))
			task.module.set(project.name)
			/** A server has a browser client, `binaries.executable()`, or no `js` target at all when no page holds an island. */
			task.entry.set(project.provider {
				val js = kotlin.targets.withType(KotlinJsIrTarget::class.java)
				js.isEmpty() || js.any { target -> target.binaries.any { it is Executable } }
			})
			task.jvm.set(generated.map { it.dir("jvm") })
			task.jvmResources.set(generated.map { it.dir("jvmResources") })
			task.js.set(generated.map { it.dir("js") })
		}
		kotlin.sourceSets.matching { it.name == "jsMain" }.configureEach { it.kotlin.srcDir(compile.flatMap { task -> task.js }) }
		kotlin.sourceSets.matching { it.name == "jvmMain" }.configureEach { set ->
			set.kotlin.srcDir(compile.flatMap { it.jvm })
			set.resources.srcDir(compile.flatMap { it.jvmResources })
		}
		kotlin.targets.withType(KotlinJsIrTarget::class.java).configureEach { target ->
			target.compilerOptions {
				this.target.set("es2020")
				moduleKind.set(JsModuleKind.MODULE_ES)
				freeCompilerArgs.add("-Xgenerate-polyfills=false")
			}
			target.binaries.withType(Executable::class.java).matching { it.mode == KotlinJsBinaryMode.PRODUCTION }.configureEach { binary ->
				binary.linkTask.configure { link ->
					link.compilerOptions.freeCompilerArgs.addAll(
						"-Xir-minimized-member-names", "-Xir-generate-inline-anonymous-functions", "-Xenable-advanced-optimizations",
					)
				}
			}
			target.binaries.withType(Executable::class.java)
				.matching { it.mode == (if (development) KotlinJsBinaryMode.DEVELOPMENT else KotlinJsBinaryMode.PRODUCTION) && it.compilation.name == "main" }
				.configureEach { binary ->
					val bundle = project.tasks.register("bundleLitheClient", BundleLitheClient::class.java) { task ->
						task.description = "Bundles and minifies the client of the pages into the resources of the server."
						task.linked.set(binary.linkTask.flatMap { it.destinationDirectory })
						task.entry.set(binary.mainFileName)
						task.minify.set(!development)
						task.cache.set(project.gradle.gradleUserHomeDir.resolve("caches/lithe"))
						task.output.set(generated.map { it.dir("client") })
					}
					kotlin.sourceSets.matching { it.name == "jvmMain" }.configureEach { it.resources.srcDir(bundle.flatMap { task -> task.output }) }
				}
		}
	}

	private companion object {
		const val KOBWEB = "com.varabyte.kobweb.application"
	}
}
