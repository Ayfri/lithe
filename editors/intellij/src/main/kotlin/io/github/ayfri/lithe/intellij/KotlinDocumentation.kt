package io.github.ayfri.lithe.intellij

import com.intellij.model.Pointer
import com.intellij.platform.backend.documentation.DocumentationResult
import com.intellij.platform.backend.documentation.DocumentationTarget
import com.intellij.platform.backend.documentation.DocumentationTargetProvider
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.pom.Navigatable
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.SmartPointerManager
import com.intellij.psi.util.PsiTreeUtil

/**
 * The documentation of the Kotlin symbol at the caret of a `.lithe` file, built from the declaration the IDE resolves: its signature and its doc comment.
 * The IDE builds that documentation for its own Kotlin files through `psiDocumentationTargets`, which is internal API and fails the Plugin Verifier, and K2
 * registers no public provider, so this reads the PSI of the declaration without the Kotlin plugin.
 */
internal class KotlinDocumentationProvider : DocumentationTargetProvider {
	override fun documentationTargets(file: PsiFile, offset: Int): List<DocumentationTarget> =
		listOfNotNull(kotlinTarget(file, offset)?.let(::KotlinDocumentationTarget))
}

private class KotlinDocumentationTarget(private val element: PsiElement) : DocumentationTarget {
	override fun createPointer(): Pointer<KotlinDocumentationTarget> {
		val pointer = SmartPointerManager.createPointer(element)
		return Pointer { pointer.element?.let(::KotlinDocumentationTarget) }
	}

	override fun computePresentation() = TargetPresentation.builder((element as? PsiNamedElement)?.name.orEmpty())
		.icon(element.getIcon(0))
		.locationText(element.containingFile?.name.orEmpty())
		.presentation()

	override val navigatable get() = element as? Navigatable

	/** A symbol of a library resolves to decompiled code, which keeps no doc comment: the sources the IDE attached are behind its navigation element. */
	override fun computeDocumentation(): DocumentationResult? {
		val declaration = element.navigationElement
		val comment = PsiTreeUtil.getChildOfType(declaration, PsiComment::class.java)?.takeIf { it.text.startsWith("/**") }
		val signature = signatureOf(declaration.text.let { if (comment == null) it else it.removePrefix(comment.text) })
		if (signature.isEmpty()) return null
		val doc = comment?.text.orEmpty().removePrefix("/**").removeSuffix("*/").lines().joinToString("\n") { it.trim().removePrefix("*").trim() }.trim()
		return DocumentationResult.documentation("<pre>${signature.escaped()}</pre>" + if (doc.isEmpty()) "" else "<p>${doc.escaped().replace("\n", "<br>")}</p>")
	}
}

/**
 * The header of a declaration: its text up to the body (`{`) or the initializer (` = `) that sits outside its parentheses and strings, so a default value
 * (`fun f(a: Int = 1)`, `class Box(val size: Int = 1)`) or a lambda in a parameter stays in it.
 */
internal fun signatureOf(declaration: String): String {
	val text = declaration.trim()
	var depth = 0
	var quote = '\u0000'
	for ((index, char) in text.withIndex()) {
		when {
			quote != '\u0000' -> if (char == quote && text[index - 1] != '\\') quote = '\u0000'
			char == '"' || char == '\'' -> quote = char
			char == '(' || char == '[' -> depth++
			char == ')' || char == ']' -> depth--
			depth > 0 -> Unit
			char == '{' -> return text.substring(0, index).trim()
			char == '=' && index > 0 && text[index - 1] == ' ' && text.getOrNull(index + 1) == ' ' -> return text.substring(0, index).trim()
		}
	}
	return text.lineSequence().first().trim()
}

private fun String.escaped() = replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
