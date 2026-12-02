package io.github.ayfri.lithe.intellij

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspClientManager
import org.eclipse.lsp4j.Hover
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.jsonrpc.services.JsonRequest
import org.eclipse.lsp4j.services.LanguageServer
import java.util.concurrent.CompletableFuture

/** [length] characters of the `.lithe` file from [offset] on are copied to the generated Kotlin at the 0-based [line] and [column]. */
internal class KotlinCopy(val line: Int, val column: Int, val length: Int, val offset: Int)

/** The answer of `lithe/kotlinMap`: the Kotlin a `.lithe` file compiles to and where each of its places comes from. */
internal class KotlinMap(val code: String, val copies: List<KotlinCopy>)

/**
 * [text] is the file as the editor has it, or with a placeholder where a name is being typed, so the answer never depends on what the server was told last.
 * [components] is false: [ComponentDeclarations] declares the components of the module, which the server would declare in the file a second time.
 */
internal class KotlinMapParams(val textDocument: TextDocumentIdentifier, val text: String, val components: Boolean = false)

internal class DocumentParams(val textDocument: TextDocumentIdentifier)

/** The header of the component [name] of the file at [uri], as a Kotlin file of the package [packageName], see `lithe/componentStubs`. */
internal class ComponentStub(val uri: String, val packageName: String, val name: String, val code: String)

/** [kotlin]: the editor resolves the Kotlin itself, so the server leaves out its guesses about the libraries. */
internal class LitheHoverParams(val textDocument: TextDocumentIdentifier, val position: Position, val kotlin: Boolean = true)

/** The server of Lithe, which answers requests the language server protocol has no name for. */
internal interface LitheServer : LanguageServer {
	/** The Kotlin of a `.lithe` file in any module and its source map, null for a file that doesn't compile. */
	@JsonRequest("lithe/kotlinMap")
	fun kotlinMap(params: KotlinMapParams): CompletableFuture<KotlinMap?>

	/** The headers of the components of the project of a file, empty for a Gradle module, see [ComponentStubs]. */
	@JsonRequest("lithe/componentStubs")
	fun componentStubs(params: DocumentParams): CompletableFuture<List<ComponentStub>>

	/** The hover of `textDocument/hover` for an editor that resolves the Kotlin itself. */
	@JsonRequest("lithe/hover")
	fun litheHover(params: LitheHoverParams): CompletableFuture<Hover?>
}

/** The client of the server of Lithe in [project], null until a `.lithe` file opens. */
internal fun litheClient(project: Project): LspClient? = LspClientManager.getInstance(project).getClients(LitheLspIntegrationProvider::class.java).firstOrNull()

/** Where a position of the `.lithe` file is in its generated Kotlin and back, as offsets of the two texts. */
internal class KotlinMapping(val code: String, private val copies: List<KotlinCopy>) {
	private val lineStarts = buildList {
		add(0)
		code.forEachIndexed { index, char -> if (char == '\n') add(index + 1) }
	}

	/** The offset in the Kotlin of the source at [offset], null where it holds no Kotlin, like markup. A piece copied several times gives its first copy. */
	fun generated(offset: Int): Int? {
		val copy = copies.firstOrNull { offset >= it.offset && offset <= it.offset + it.length } ?: return null
		return lineStarts[copy.line] + copy.column + offset - copy.offset
	}

	/** The offset in the `.lithe` file of the Kotlin at [generated], null for Kotlin the compiler wrote itself. */
	fun source(generated: Int): Int? {
		val line = lineStarts.binarySearch(generated).let { if (it >= 0) it else -it - 2 }
		val column = generated - lineStarts[line]
		val copy = copies.lastOrNull { it.line == line && column >= it.column && column <= it.column + it.length } ?: return null
		return copy.offset + column - copy.column
	}

	/** The range of the `.lithe` file that [generated] is copied from, null when either end is Kotlin the compiler wrote itself. */
	fun source(generated: TextRange): TextRange? {
		val start = source(generated.startOffset) ?: return null
		val end = source(generated.endOffset) ?: return null
		return TextRange(start, maxOf(start, end))
	}
}

/**
 * Asks the server for the Kotlin of [file], which holds [text]. The file isn't read from disk by the IDE: it is analyzed in memory, in the module of the `.lithe`
 * file, so a module of the Kotlin toolchain gets the same analysis as a Gradle project and nothing waits for a build, a sync or a file watcher. Null where the
 * server isn't running or the file doesn't compile.
 */
internal fun kotlinMap(project: Project, file: VirtualFile, text: String): KotlinMapping? {
	val client = litheClient(project) ?: return null
	val params = KotlinMapParams(client.getDocumentIdentifier(file), text)
	val map = client.sendRequestSync(LspClient.DEFAULT_REQUEST_TIMEOUT_MS) { (it as LitheServer).kotlinMap(params) } ?: return null
	return KotlinMapping(map.code, map.copies)
}
