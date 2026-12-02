package io.github.ayfri.lithe.intellij

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.ExternalAnnotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.components.service
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.analysis.api.diagnostics.KaSeverity
import org.jetbrains.kotlin.analysis.api.diagnostics.diagnostics
import org.jetbrains.kotlin.analysis.api.session.analyze
import org.jetbrains.kotlin.psi.KtImportDirective

/** The package of the runtime, which the Kotlin of every component imports. */
private const val RUNTIME = "io.github.ayfri.lithe."

/** An error of the Kotlin plugin at [range] of the `.lithe` file. */
internal class KotlinError(val range: TextRange, val message: String)

/**
 * The errors the Kotlin plugin finds in the Kotlin a `.lithe` file compiles to, at the places of the file they come from. An error in what the compiler writes
 * itself, which no place of the file holds, isn't the user's to fix and isn't shown. Warnings aren't shown either: the generated code holds what a person
 * wouldn't write, and the server already warns about the component. Registered in `lithe-kotlin.xml`.
 */
internal class KotlinErrors : ExternalAnnotator<PsiFile, List<KotlinError>>() {
	override fun collectInformation(file: PsiFile) = file.takeIf { it.virtualFile?.extension == "lithe" }

	/**
	 * Off the event thread, which the request to the server needs. Where an import of the runtime of Lithe, which every component has, doesn't resolve, the IDE
	 * doesn't know the dependencies of the module yet (before an import or a sync, or outside a module), so every name would be an error: none is shown.
	 * Nor before the server first tells the components of the module, which would all be unresolved.
	 */
	override fun doAnnotate(file: PsiFile): List<KotlinError> {
		val snapshot = kotlinSnapshot(file) ?: return emptyList()
		if (!file.project.service<ComponentStubs>().ready) return emptyList()
		return runReadActionBlocking {
			analyze(snapshot.file) {
				val errors = snapshot.file.diagnostics().filter { it.severity == KaSeverity.ERROR }.toList()
				if (errors.any { PsiTreeUtil.getParentOfType(it.psi, KtImportDirective::class.java)?.importPath?.pathStr?.startsWith(RUNTIME) == true }) return@analyze emptyList()
				errors.flatMap { diagnostic -> diagnostic.textRanges.mapNotNull { range -> snapshot.mapping.source(range)?.let { KotlinError(it, diagnostic.defaultMessage) } } }
			}
		}
	}

	override fun apply(file: PsiFile, errors: List<KotlinError>, holder: AnnotationHolder) {
		for (error in errors) holder.newAnnotation(HighlightSeverity.ERROR, error.message).range(error.range).create()
	}
}
