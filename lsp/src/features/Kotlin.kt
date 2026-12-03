package io.github.ayfri.lithe.lsp.features

import io.github.ayfri.lithe.compiler.CompileOptions
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.SourceMap
import io.github.ayfri.lithe.compiler.compile
import io.github.ayfri.lithe.compiler.editor.EditorFile
import io.github.ayfri.lithe.lsp.Analyzed
import io.github.ayfri.lithe.lsp.DocumentParams
import io.github.ayfri.lithe.lsp.Position
import io.github.ayfri.lithe.lsp.PositionParams
import io.github.ayfri.lithe.lsp.Router
import io.github.ayfri.lithe.lsp.Session
import io.github.ayfri.lithe.lsp.TextDocumentIdentifier
import io.github.ayfri.lithe.workspace.KotlinModule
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
		kotlinMap(params.text?.let { Analyzed(EditorFile(file.file.key, LitheSource(file.source.id, it)), file.options, file.project, file.module) } ?: file, params.components)
	}
	request<DocumentParams, List<ComponentStub>>("lithe/componentStubs") { params ->
		componentStubs(session, session.analyze(params.textDocument.uri))
	}
}

/** [components]: false for an editor that declares the components of the module itself, from `lithe/componentStubs`. */
@Serializable data class KotlinMapParams(val textDocument: TextDocumentIdentifier, val text: String? = null, val components: Boolean = true)

/** The header of the component [name] of the file at [uri], as a Kotlin file of its package with the imports its types need. */
@Serializable data class ComponentStub(val uri: String, val packageName: String, val name: String, val code: String)

/**
 * `lithe/componentStubs`: the header of each component of the project of a file of a module of the Kotlin toolchain, for an editor that declares them to its
 * Kotlin analysis itself, so a component resolves from any file of the module, its imports included. Empty for a Gradle module, whose build writes the Kotlin
 * to a source folder the editor reads.
 */
internal fun componentStubs(session: Session, file: Analyzed): List<ComponentStub> {
	if (file.module?.gradle != false) return emptyList()
	return file.project.components.mapNotNull { component ->
		val js = browserKotlin(component.source, file.options) ?: return@mapNotNull null
		val header = header(js, component.name) ?: return@mapNotNull null
		val head = js.lines().filter { it.startsWith("package ") || it.startsWith("import ") }
		ComponentStub(session.uri(component.file), component.source.packageName, component.name, (head + "" + "$header {}").joinToString("\n", postfix = "\n"))
	}
}

/** The Kotlin [source] compiles to for the browser with the options of the file that asks, without source maps, null when it doesn't compile. */
private fun browserKotlin(source: LitheSource, options: CompileOptions): String? =
	compile(source, CompileOptions(options.constants, options.module, options.states, options.comments, components = options.components)).component?.js

/** The 0-based [line] and [column] of the generated Kotlin where [length] characters of the `.lithe` file from [offset] on are copied. */
@Serializable data class KotlinCopy(val line: Int, val column: Int, val length: Int, val offset: Int)

/** The Kotlin a component compiles to for the browser and where each of its places comes from, in any module, since an editor that analyzes it keeps it in memory. */
@Serializable data class KotlinMap(val code: String, val copies: List<KotlinCopy>)

/**
 * `lithe/kotlinMap`: the Kotlin of a `.lithe` file and the copies of the source in it, so an editor with a Kotlin analysis maps positions both ways without
 * asking again. With `text`, the file as the editor would have it, which completion uses to put a placeholder name where a member is being typed. Without
 * [components], the components it calls aren't declared in it, see [withCalledComponents]. Null for a file that doesn't compile.
 */
internal fun kotlinMap(file: Analyzed, components: Boolean = true): KotlinMap? {
	val options = file.options
	val mapped = CompileOptions(options.constants, options.module, options.states, options.comments, sourceMaps = true, options.components)
	val component = compile(file.source, mapped).component ?: return null
	val copies = (component.jsMap ?: return null).segments().map { KotlinCopy(it.line, it.column, it.length, it.offset) }
	if (file.module?.gradle != false || !components) return KotlinMap(component.js, copies)
	return withCalledComponents(file, component.js, copies)
}

/**
 * [code] with the components [file] calls declared in it, for a module of the Kotlin toolchain, whose generated Kotlin is in no source folder the IDE reads:
 * without them, every component used is an unresolved reference, and so is everything in its children. Each is the header of its function with an empty
 * body, at the end, in the package of the file, with the imports its types need after the ones of the file: the places of the map below them move down. The
 * import of a component of another package is a blank line, whose places leave the map: it would name what the IDE can't see, and the call reaches the
 * declaration of the file without it. A Gradle module needs none of this, its build writes the Kotlin to a source folder.
 */
private fun withCalledComponents(file: Analyzed, code: String, copies: List<KotlinCopy>): KotlinMap {
	val written = code.lines()
	val own = written.filterTo(HashSet()) { it.startsWith("import ") }
	val imported = own.mapTo(HashSet()) { it.removePrefix("import ").trim() }
	val called = file.project.components.filter { other ->
		other.file.key != file.file.key && (other.qualifiedName in imported || other.source.packageName == file.source.packageName)
	}
	val componentImports = called.mapTo(HashSet()) { "import ${it.qualifiedName}" }
	val blank = written.indices.filterTo(HashSet()) { written[it].trim() in componentImports }
	val lines = written.mapIndexed { index, line -> if (index in blank) "" else line }
	val kept = copies.filter { it.line !in blank }
	val compiled = called.mapNotNull { browserKotlin(it.source, file.options)?.let { js -> it.name to js } }
	val imports = compiled.flatMap { (_, js) -> js.lines().filter { it.startsWith("import ") && it !in own } }.distinct()
	val stubs = compiled.mapNotNull { (name, js) -> header(js, name)?.let { "$it {}" } }
	if (stubs.isEmpty()) return KotlinMap(code, copies)
	val after = written.indexOfLast { it.startsWith("import ") }.let { if (it >= 0) it + 1 else written.indexOfFirst { line -> line.startsWith("package ") } + 1 }
	val shifted = kept.map { if (it.line >= after) KotlinCopy(it.line + imports.size, it.column, it.length, it.offset) else it }
	val text = (lines.subList(0, after) + imports + lines.subList(after, lines.size)).joinToString("\n") + stubs.joinToString("\n\n", prefix = "\n\n", postfix = "\n")
	return KotlinMap(text, shifted)
}

/** The header of the function [name] of the Kotlin [js] of a component, its context included, up to the parenthesis that closes its parameters. */
private fun header(js: String, name: String): String? {
	val function = js.indexOf("\nfun $name(").takeIf { it >= 0 } ?: return null
	val start = js.lastIndexOf("\ncontext(", function).takeIf { it >= 0 && js.substring(it + 1, function).lines().size == 1 }?.plus(1) ?: (function + 1)
	var depth = 0
	val open = js.indexOf('(', function + "\nfun $name".length)
	val close = (open..<js.length).firstOrNull { index ->
		when (js[index]) {
			'(' -> depth++
			')' -> depth--
		}
		depth == 0
	} ?: return null
	return js.substring(start, close + 1)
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
	val target = generatedFile(module, source.packageName, source.componentName)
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

/** The file the Gradle plugin writes the browser Kotlin of a component to, see `CompileLithe` and `CompileLitheServer`. */
private fun generatedFile(module: KotlinModule, packageName: String, component: String): Path =
	module.dir.resolve(if (module.server) "build/generated/lithe/server/js" else "build/generated/lithe/kotlin")
		.resolve(packageName.replace('.', '/')).resolve("$component.lithe.kt")
