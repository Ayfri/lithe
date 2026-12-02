package io.github.ayfri.lithe.intellij

import com.intellij.codeInsight.hints.declarative.HintFormat
import com.intellij.codeInsight.hints.declarative.InlayHintsCollector
import com.intellij.codeInsight.hints.declarative.InlayHintsProvider
import com.intellij.codeInsight.hints.declarative.InlayTreeSink
import com.intellij.codeInsight.hints.declarative.InlineInlayPosition
import com.intellij.codeInsight.hints.declarative.OwnBypassCollector
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.eclipse.lsp4j.InlayHintParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.jetbrains.kotlin.analysis.api.expressions.returnType
import org.jetbrains.kotlin.analysis.api.renderer.render
import org.jetbrains.kotlin.analysis.api.renderer.types.impl.KaTypeRendererForSource
import org.jetbrains.kotlin.analysis.api.session.analyze
import org.jetbrains.kotlin.analysis.api.types.KaErrorType
import org.jetbrains.kotlin.psi.KtDeclarationWithReturnType
import org.jetbrains.kotlin.types.Variance

/** A declaration of the script whose type Kotlin infers: `val doubled by derived { }`, `var items by state(load())`. */
private val INFERRED = Regex("\\b(?:val|var)\\s+([A-Za-z_]\\w*)\\s+by\\s+(?:derived|state)\\b")

/** The value a block declares without writing its type: `@if (val user = currentUser())`, also `@else if`, `@when` and `@await`. */
private val BLOCK_VALUE = Regex("@(?:if|when|await|else\\s+if)\\s*\\(\\s*val\\s+([A-Za-z_]\\w*)\\s*=(?!=)")

/**
 * The type Kotlin infers for a `derived` or `state` declaration, and for a value that `@if`, `@when` or `@await` declares, after its name: what the VS Code
 * extension shows from a Kotlin language server. A place the server already hints, from a literal, keeps that hint alone. Registered in `lithe-kotlin.xml`.
 */
internal class KotlinTypeHints : InlayHintsProvider {
	override fun createCollector(file: PsiFile, editor: Editor): InlayHintsCollector? = if (file.virtualFile?.extension == "lithe") Collector else null

	private object Collector : OwnBypassCollector {
		override fun collectHintsForFile(file: PsiFile, sink: InlayTreeSink) {
			val document = file.viewProvider.document ?: return
			val snapshot = kotlinSnapshot(file) ?: return
			val text = document.charsSequence
			val hinted = serverHints(file, document)
			for (name in (INFERRED.findAll(text) + BLOCK_VALUE.findAll(text)).map { it.groups[1]!!.range }) {
				if (name.last + 1 in hinted) continue
				val declaration = snapshot.file.findElementAt(snapshot.mapping.generated(name.first) ?: continue)
					?.let { PsiTreeUtil.getParentOfType(it, KtDeclarationWithReturnType::class.java) } ?: continue
				/** An error type renders as the name it was looked up by (`getValue`), which is no type to show. */
				val type = analyze(declaration) { declaration.returnType.takeUnless { it is KaErrorType }?.render(KaTypeRendererForSource.WITH_SHORT_NAMES, Variance.INVARIANT) } ?: continue
				sink.addPresentation(InlineInlayPosition(name.last + 1, relatedToPrevious = true), hintFormat = HintFormat.default) { text(": $type") }
			}
		}
	}
}

/** The offsets where the server gives an inlay hint, which the hints of the protocol show already. */
private fun serverHints(file: PsiFile, document: Document): Set<Int> {
	val client = LspClientManager.getInstance(file.project).getClients(LitheLspIntegrationProvider::class.java).firstOrNull() ?: return emptySet()
	val end = document.lineCount - 1
	val params = InlayHintParams(client.getDocumentIdentifier(file.virtualFile), Range(Position(0, 0), Position(end, document.getLineEndOffset(end) - document.getLineStartOffset(end))))
	val hints = client.sendRequestSync(LspClient.DEFAULT_REQUEST_TIMEOUT_MS) { it.textDocumentService.inlayHint(params) } ?: return emptySet()
	return hints.mapTo(HashSet()) { document.getLineStartOffset(it.position.line) + it.position.character }
}
