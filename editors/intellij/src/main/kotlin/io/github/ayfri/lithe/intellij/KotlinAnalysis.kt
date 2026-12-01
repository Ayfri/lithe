package io.github.ayfri.lithe.intellij

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.TextDocumentPositionParams
import org.eclipse.lsp4j.jsonrpc.services.JsonRequest
import org.eclipse.lsp4j.services.LanguageServer
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

/** The answer of `lithe/kotlinPosition`: the file the Kotlin of a `.lithe` file is written to, and the place of a position of the `.lithe` file in it. */
internal class KotlinPosition(val uri: String, val position: Position)

/** The server of Lithe, which answers a request the language server protocol has no name for. */
internal interface LitheServer : LanguageServer {
	/** The place of the Kotlin a position of a `.lithe` file compiles to, null where it holds no Kotlin, like markup, or in a project that isn't a Gradle one. */
	@JsonRequest("lithe/kotlinPosition")
	fun kotlinPosition(params: TextDocumentPositionParams): CompletableFuture<KotlinPosition?>
}

/** The suffix of the Kotlin files the Gradle plugin writes for the components, which this analysis never answers with: the server covers the `.lithe` file itself. */
private const val GENERATED = ".lithe.kt"

/**
 * What the Kotlin of the IDE resolves the Kotlin at [offset] of a `.lithe` file to, or null where there is none or where it is declared by the component itself.
 *
 * The server maps [offset] to the Kotlin the component compiles to, in the folder the Gradle plugin registers as a source directory, so the IDE analyzes it
 * with the project, the same as the Kotlin of the project that calls the component. The server writes that file with the text of the editor, and the IDE reads
 * the change through its file watcher: the refresh asked here is asynchronous, since it can't run under the read lock of a provider, so the first answer after a
 * change can still come from the file before it.
 */
internal fun kotlinTarget(file: PsiFile, offset: Int): PsiElement? {
	val source = file.virtualFile?.takeIf { it.extension == "lithe" } ?: return null
	val document = file.viewProvider.document ?: return null
	val line = document.getLineNumber(offset)
	val client = LspClientManager.getInstance(file.project).getClients(LitheLspIntegrationProvider::class.java).firstOrNull() ?: return null
	val params = TextDocumentPositionParams(client.getDocumentIdentifier(source), Position(line, offset - document.getLineStartOffset(line)))
	val target = client.sendRequestSync(LspClient.DEFAULT_REQUEST_TIMEOUT_MS) { (it as LitheServer).kotlinPosition(params) } ?: return null
	val path = Path.of(URI(target.uri))
	val generated = LocalFileSystem.getInstance().also { it.refreshNioFiles(listOf(path), true, false, null) }.findFileByNioFile(path) ?: return null
	val text = FileDocumentManager.getInstance().getDocument(generated) ?: return null
	val place = target.position.takeIf { it.line < text.lineCount } ?: return null
	val at = (text.getLineStartOffset(place.line) + place.character).coerceAtMost(text.getLineEndOffset(place.line))
	val resolved = PsiManager.getInstance(file.project).findFile(generated)?.findReferenceAt(at)?.resolve() ?: return null
	return resolved.takeUnless { it.containingFile?.name?.endsWith(GENERATED) == true }
}

/**
 * Go to the declaration of the Kotlin symbol at the caret, next to the one the server finds in the file. The documentation of that symbol isn't shown on hover:
 * the IDE builds it from its Kotlin plugin through `psiDocumentationTargets`, which is internal API, and K2 has no public documentation provider to ask.
 */
internal class KotlinGotoDeclarationHandler : GotoDeclarationHandler {
	override fun getGotoDeclarationTargets(sourceElement: PsiElement?, offset: Int, editor: Editor): Array<PsiElement>? =
		sourceElement?.containingFile?.let { kotlinTarget(it, offset) }?.let { arrayOf(it) }
}
