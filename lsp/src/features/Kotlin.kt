package io.github.ayfri.lithe.lsp.features

import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.SourceMap
import io.github.ayfri.lithe.compiler.compile
import io.github.ayfri.lithe.lsp.Analyzed
import io.github.ayfri.lithe.lsp.Position
import io.github.ayfri.lithe.lsp.PositionParams
import io.github.ayfri.lithe.lsp.Router
import io.github.ayfri.lithe.lsp.Session
import kotlinx.serialization.Serializable
import java.nio.file.Files
import java.nio.file.Path

/** A place of the Kotlin a `.lithe` file compiles to, in the file at [uri]. */
@Serializable data class KotlinPosition(val uri: String, val position: Position)

/**
 * `lithe/kotlinPosition`: where the Kotlin at a position of a `.lithe` file of a Gradle project is in the Kotlin the browser runs, so an editor asks a
 * Kotlin language server about it, null where the file holds no Kotlin there, like markup. The answer names the file the Gradle plugin writes, which the
 * Gradle project compiles, so the Kotlin server reads it with the whole project. It is written with the text the editor holds, unless it holds it already,
 * since the plugin only writes it on a build.
 */
fun Router.kotlin(session: Session) {
	request<PositionParams, KotlinPosition?>("lithe/kotlinPosition") { params ->
		session.at(params) { file, offset -> kotlinPosition(file, offset) }
	}
}

/** The Kotlin of a file as written to [target], with where each of its places comes from. */
class GeneratedKotlin(val target: Path, val code: String, val map: SourceMap) {
	/** Written again when a build cleaned it away, so the stat is the only cost of a question about the same text. */
	fun written(): Path {
		if (!Files.isRegularFile(target)) {
			Files.createDirectories(target.parent)
			Files.writeString(target, code)
		}
		return target
	}
}

/** Compiles [file] once per text, since an editor asks about its Kotlin on every hover. Null outside a Gradle project and for a file that doesn't compile. */
internal fun generatedKotlin(file: Analyzed): GeneratedKotlin? {
	val module = file.module?.takeIf { it.gradle } ?: return null
	val options = file.options
	val mapped = CompileOptions(options.constants, options.module, options.states, options.comments, sourceMaps = true, options.components)
	val component = compile(file.source, mapped).component ?: return null
	val source = file.source
	val target = generatedFile(module.dir, source.packageName, source.componentName)
	/** The Gradle plugin writes the same file with its own options, so the text of the editor goes to disk whenever it differs. */
	if (!Files.isRegularFile(target) || Files.readString(target) != component.js) {
		Files.createDirectories(target.parent)
		Files.writeString(target, component.js)
	}
	return GeneratedKotlin(target, component.js, component.jsMap ?: return null)
}

internal fun kotlinPosition(file: Analyzed, offset: Int): KotlinPosition? {
	val kotlin = file.kotlin ?: return null
	val place = kotlin.map.generated(offset) ?: return null
	return KotlinPosition(kotlin.written().toUri().toString(), Position(place.line - 1, place.column - 1))
}

/** The file the Gradle plugin writes the Kotlin of a component to, see `CompileLithe`. */
private fun generatedFile(project: Path, packageName: String, component: String): Path =
	project.resolve("build/generated/lithe/kotlin").resolve(packageName.replace('.', '/')).resolve("$component.lithe.kt")
