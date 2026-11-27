package io.github.ayfri.lithe.lsp.features

import io.github.ayfri.lithe.compiler.editor.Declaration
import io.github.ayfri.lithe.compiler.editor.Location
import io.github.ayfri.lithe.compiler.editor.PartKind
import io.github.ayfri.lithe.compiler.editor.formatCss
import io.github.ayfri.lithe.compiler.editor.outline
import io.github.ayfri.lithe.compiler.editor.references
import io.github.ayfri.lithe.lsp.Analyzed
import io.github.ayfri.lithe.lsp.CodeLens
import io.github.ayfri.lithe.lsp.Command
import io.github.ayfri.lithe.lsp.DocumentParams
import io.github.ayfri.lithe.lsp.ExecuteCommandParams
import io.github.ayfri.lithe.lsp.LogMessageParams
import io.github.ayfri.lithe.lsp.PROTOCOL
import io.github.ayfri.lithe.lsp.Position
import io.github.ayfri.lithe.lsp.Range
import io.github.ayfri.lithe.lsp.RequestFailed
import io.github.ayfri.lithe.lsp.Router
import io.github.ayfri.lithe.lsp.Session
import io.github.ayfri.lithe.lsp.ShowDocumentParams
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/** The commands of the server, named apart from the ones an editor extension registers. */
const val SHOW_GENERATED = "lithe.server.showGenerated"
const val SHOW_USAGE = "lithe.server.showUsage"

/** The outputs of a component a lens opens, by the title of the lens. */
private enum class Output(val title: String, val extension: String) {
	Js("Generated Kotlin/JS", "js.kt"),
	Jvm("Generated Kotlin/JVM", "jvm.kt"),
	Css("Generated CSS", "css"),
}

/** The component of [uri], or what its script declares at [offset]. */
@Serializable
private data class Counted(val uri: String, val offset: Int? = null)

private fun Analyzed.declaration(offset: Int?): Declaration =
	(if (offset == null) project.componentOf(file.key)?.declaration else declarations.firstOrNull { it.name.start == offset })
		?: throw RequestFailed("the declaration has moved", RequestFailed.CONTENT_MODIFIED)

/** The uses of a declaration, the imports that name it aside. */
private fun Session.usages(counted: Counted): List<Location> {
	val declaration = analyze(counted.uri).declaration(counted.offset)
	return references(declaration, workspace.indexes(declaration), includeDeclaration = false).filterNot { location ->
		val content = location.file.content
		content.substring(content.lastIndexOf('\n', location.span.start) + 1, location.span.start).trimStart().startsWith("import ")
	}
}

/**
 * Lenses over a component and what its script declares, with how often each is used, and over a component one that opens each output of the compiler.
 * Without a command of the editor that lists places, a click on a count opens the next use.
 */
fun Router.codeLenses(session: Session) {
	/** How many times each count was clicked. */
	val clicks = HashMap<Counted, Int>()

	request<DocumentParams, List<CodeLens>>("textDocument/codeLens") { params ->
		val uri = params.textDocument.uri
		val file = session.analyze(uri)
		val top = Range(Position(0, 0), Position(0, 0))
		fun counted(range: Range, offset: Int?) = CodeLens(range, data = PROTOCOL.encodeToJsonElement(Counted(uri, offset)))

		buildList {
			val styled = outline(file.source).children.any { it.kind == PartKind.Style }
			if (session.client.showsDocuments) for (output in Output.entries) {
				if (output == Output.Css && !styled) continue
				add(CodeLens(top, Command(output.title, SHOW_GENERATED, listOf(JsonPrimitive(uri), JsonPrimitive(output.name)))))
			}
			if (session.client.referencesCommand == null && !session.client.showsDocuments) return@buildList
			add(counted(top, null))
			for (declaration in file.declarations) add(counted(file.positions.range(declaration.name), declaration.name.start))
		}
	}

	request<CodeLens, CodeLens>("codeLens/resolve") { lens ->
		val data = lens.data ?: return@request lens
		val counted = PROTOCOL.decodeFromJsonElement<Counted>(data)
		val locations = session.usages(counted)
		val title = when (locations.size) {
			0 -> "no usages"
			1 -> "1 usage"
			else -> "${locations.size} usages"
		}
		val listing = session.client.referencesCommand
		val command = if (listing == null) Command(title, SHOW_USAGE, listOf(data)) else {
			val places = PROTOCOL.encodeToJsonElement(locations.map(session::location))
			Command(title, listing, listOf(JsonPrimitive(counted.uri), PROTOCOL.encodeToJsonElement(lens.range.start), places))
		}
		lens.copy(command = command)
	}

	request<ExecuteCommandParams, JsonElement?>("workspace/executeCommand") { params ->
		when (params.command) {
			SHOW_GENERATED -> {
				val (uri, output) = params.arguments.map { it.jsonPrimitive.content }
				session.showGenerated(uri, Output.valueOf(output))
			}
			SHOW_USAGE -> {
				val counted = PROTOCOL.decodeFromJsonElement<Counted>(params.arguments.single())
				val locations = session.usages(counted)
				if (locations.isNotEmpty()) {
					val clicked = clicks.merge(counted, 1, Int::plus)!! - 1
					val location = session.location(locations[clicked % locations.size])
					session.show(ShowDocumentParams(location.uri, selection = location.range))
				}
			}
			else -> throw RequestFailed("`${params.command}` isn't a command of the server", RequestFailed.INVALID_PARAMS)
		}
		null
	}
}

private fun Session.show(params: ShowDocumentParams) = call("window/showDocument", PROTOCOL.encodeToJsonElement(params))

/** Writes what the compiler makes of the component of [uri] to the temporary folder of the system, and opens it. */
private fun Session.showGenerated(uri: String, output: Output) {
	val file = analyze(uri)
	val component = file.compiled.component
	if (component == null) {
		notify("window/showMessage", LogMessageParams(1, "Fix the errors of ${file.source.componentName} to see what it compiles to."))
		return
	}
	val text = when (output) {
		Output.Js -> component.js
		Output.Jvm -> component.jvm
		Output.Css -> formatCss(component.css.orEmpty())
	}
	/** Two components of one name stay apart. */
	val folder = Path.of(System.getProperty("java.io.tmpdir"), "lithe", "generated", file.file.key.hashCode().toUInt().toString(16))
	val written = folder.createDirectories().resolve("${file.source.componentName}.${output.extension}")
	written.writeText(text)
	show(ShowDocumentParams(written.toUri().toString()))
}
