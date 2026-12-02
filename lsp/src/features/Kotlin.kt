package io.github.ayfri.lithe.lsp.features

import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.SourceMap
import io.github.ayfri.lithe.compiler.compile
import io.github.ayfri.lithe.compiler.editor.EditorFile
import io.github.ayfri.lithe.lsp.Analyzed
import io.github.ayfri.lithe.lsp.Position
import io.github.ayfri.lithe.lsp.PositionParams
import io.github.ayfri.lithe.lsp.Router
import io.github.ayfri.lithe.lsp.Session
import io.github.ayfri.lithe.lsp.TextDocumentIdentifier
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
	request<KotlinMapParams, KotlinMap?>("lithe/kotlinMap") { params ->
		val file = session.analyze(params.textDocument.uri)
		kotlinMap(params.text?.let { Analyzed(EditorFile(file.file.key, LitheSource(file.source.id, it)), file.options, file.project, file.module) } ?: file)
	}
}

@Serializable data class KotlinMapParams(val textDocument: TextDocumentIdentifier, val text: String? = null)

/** The 0-based [line] and [column] of the generated Kotlin where [length] characters of the `.lithe` file from [offset] on are copied. */
@Serializable data class KotlinCopy(val line: Int, val column: Int, val length: Int, val offset: Int)

/** The Kotlin a component compiles to for the browser and where each of its places comes from, in any module, since an editor that analyzes it keeps it in memory. */
@Serializable data class KotlinMap(val code: String, val copies: List<KotlinCopy>)

/**
 * `lithe/kotlinMap`: the Kotlin of a `.lithe` file and the copies of the source in it, so an editor with a Kotlin analysis maps positions both ways without
 * asking again. With `text`, the file as the editor would have it, which completion uses to put a placeholder name where a member is being typed. Null for a
 * file that doesn't compile.
 */
internal fun kotlinMap(file: Analyzed): KotlinMap? {
	val options = file.options
	val mapped = CompileOptions(options.constants, options.module, options.states, options.comments, sourceMaps = true, options.components)
	val component = compile(file.source, mapped).component ?: return null
	return KotlinMap(component.js, (component.jsMap ?: return null).segments().map { KotlinCopy(it.line, it.column, it.length, it.offset) })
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
