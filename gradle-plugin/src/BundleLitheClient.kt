package io.github.ayfri.lithe.gradle

import io.github.ayfri.lithe.workspace.BuildCache
import io.github.ayfri.lithe.workspace.Esbuild
import io.github.ayfri.lithe.workspace.stripUnusedReferences
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * Bundles and minifies the client a server ships, from the [entry] of the production link in [linked], into `lithe/app.mjs` of [output], where the Ktor
 * plugin of Lithe reads it among the resources of the server. It runs the esbuild of site builds, downloaded into [cache] once, so it needs no Node.
 *
 * Without [minify], [linked] is the development link, whose modules go as they are into `lithe/dev`, and `lithe/app.mjs` imports its [entry]: an edit of
 * an island then takes about 4 s of Gradle instead of 8 s on `examples/ktor`, and the Ktor plugin serves those modules in development mode.
 */
@CacheableTask
abstract class BundleLitheClient : DefaultTask() {
	@get:InputDirectory
	@get:PathSensitive(PathSensitivity.RELATIVE)
	abstract val linked: DirectoryProperty

	@get:Input
	abstract val entry: Property<String>

	@get:Input
	abstract val minify: Property<Boolean>

	@get:Internal
	abstract val cache: Property<File>

	@get:OutputDirectory
	abstract val output: DirectoryProperty

	/**
	 * The link of Gradle writes one file per module, which import each other, so every one of them loses its unused property objects before esbuild
	 * bundles them, as the single file of a site build does.
	 */
	@TaskAction
	fun bundle() {
		val client = output.get().asFile.also { it.deleteRecursively() }.resolve("lithe").also { it.mkdirs() }.resolve("app.mjs")
		val linked = linked.get().asFile.listFiles().orEmpty().filter { it.extension == "mjs" }
		if (!minify.get()) {
			val modules = client.resolveSibling("dev").also { it.mkdirs() }
			for (file in linked) file.copyTo(modules.resolve(file.name))
			client.writeText("import \"./dev/${entry.get()}\";\n")
			return
		}
		val modules = temporaryDir.also { it.deleteRecursively(); it.mkdirs() }
		for (file in linked) {
			modules.resolve(file.name).writeText(stripUnusedReferences(file.readText()))
		}
		val log = StringBuilder()
		val bundled = with(log) { Esbuild(BuildCache(cache.get().toPath())).minify(modules.resolve(entry.get()).toPath(), client.toPath()) }
		if (log.isNotBlank()) logger.warn(log.trimEnd().toString())
		if (!bundled) throw GradleException("esbuild couldn't bundle the client.")
	}
}
