package io.github.ayfri.lithe.intellij

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler
import com.intellij.model.Pointer
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.richcopy.HtmlSyntaxInfoUtil
import com.intellij.openapi.project.Project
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
import com.intellij.psi.SyntaxTraverser
import org.jetbrains.kotlin.analysis.api.expressions.expressionType
import org.jetbrains.kotlin.analysis.api.renderer.render
import org.jetbrains.kotlin.analysis.api.renderer.types.impl.KaTypeRendererForSource
import org.jetbrains.kotlin.analysis.api.session.analyze
import org.jetbrains.kotlin.idea.highlighter.KotlinHighlightingColors
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.psi.KtTypeParameter
import org.jetbrains.kotlin.psi.KtUserType
import org.jetbrains.kotlin.types.Variance

/** The suffix of the Kotlin files the Gradle plugin writes for the components, which hover and go to declaration never answer with: the server covers the `.lithe` file itself. */
private const val GENERATED = ".lithe.kt"

/**
 * What the Kotlin plugin resolves the Kotlin at [offset] of a `.lithe` file to, or null where there is none or where the component declares it itself. A
 * declaration of another component is in its own generated file, which the server covers too.
 */
internal fun kotlinTarget(file: PsiFile, offset: Int): PsiElement? {
	val snapshot = kotlinSnapshot(file) ?: return null
	val at = snapshot.mapping.generated(offset) ?: return null
	val resolved = snapshot.file.findReferenceAt(at)?.resolve() ?: return null
	return resolved.takeUnless { it.containingFile?.name?.endsWith(GENERATED) == true }
}

/** The type of the expression at [offset], for what has no declaration to show, such as the implicit `it` of a lambda. */
private fun kotlinType(file: PsiFile, offset: Int): Pair<String, String>? {
	val snapshot = kotlinSnapshot(file) ?: return null
	val leaf = snapshot.file.findElementAt(snapshot.mapping.generated(offset) ?: return null) ?: return null
	val expression = PsiTreeUtil.getParentOfType(leaf, KtExpression::class.java, false) ?: return null
	val type = analyze(expression) { expression.expressionType?.render(KaTypeRendererForSource.WITH_SHORT_NAMES, Variance.INVARIANT) } ?: return null
	return leaf.text to type
}

/**
 * Go to the declaration of the Kotlin symbol at the caret, next to the one the server finds in the file. Its documentation is [KotlinDocumentationProvider].
 * Registered in `lithe-kotlin.xml`, since it needs the Kotlin plugin.
 */
internal class KotlinGotoDeclarationHandler : GotoDeclarationHandler {
	override fun getGotoDeclarationTargets(sourceElement: PsiElement?, offset: Int, editor: Editor): Array<PsiElement>? =
		sourceElement?.containingFile?.let { kotlinTarget(it, offset) }?.let { arrayOf(it) }
}

/**
 * The documentation of the Kotlin symbol at the caret of a `.lithe` file: its signature and its doc comment, or the type of what has no declaration, such as
 * `it`. The IDE builds that documentation for its own Kotlin files through `psiDocumentationTargets`, which is internal API and fails the Plugin Verifier, and
 * K2 registers no public provider, so this reads the PSI of the declaration.
 */
internal class KotlinDocumentationProvider : DocumentationTargetProvider {
	override fun documentationTargets(file: PsiFile, offset: Int): List<DocumentationTarget> {
		if (file.virtualFile?.extension != "lithe") return emptyList()
		kotlinTarget(file, offset)?.let { return listOf(KotlinDocumentationTarget(it)) }
		return listOfNotNull(kotlinType(file, offset)?.let { (name, type) -> TypeTarget(name, type) })
	}
}

private class TypeTarget(private val name: String, private val type: String) : DocumentationTarget {
	override fun createPointer(): Pointer<TypeTarget> = Pointer.hardPointer(this)

	override fun computePresentation() = TargetPresentation.builder(name).presentation()

	override fun computeDocumentation() = DocumentationResult.documentation("<pre>${"$name: $type".escaped()}</pre>")
}

private class KotlinDocumentationTarget(private val element: PsiElement) : DocumentationTarget {
	override fun createPointer(): Pointer<KotlinDocumentationTarget> {
		val pointer = SmartPointerManager.createPointer(element)
		return Pointer { pointer.element?.let(::KotlinDocumentationTarget) }
	}

	/** Only a file of the sources has a name worth showing: the metadata of the standard library (`01_collections.knm`) or a class file names nothing the user knows. */
	override fun computePresentation() = TargetPresentation.builder((element as? PsiNamedElement)?.name.orEmpty())
		.icon(element.getIcon(0))
		.locationText(element.containingFile?.takeIf { it.virtualFile?.extension in SOURCE_EXTENSIONS }?.name)
		.presentation()

	override val navigatable get() = element as? Navigatable

	/** A symbol of a library resolves to decompiled code, which keeps no doc comment: the sources the IDE attached are behind its navigation element. */
	override fun computeDocumentation(): DocumentationResult? {
		val declaration = element.navigationElement
		val comment = PsiTreeUtil.getChildOfType(declaration, PsiComment::class.java)?.takeIf { it.text.startsWith("/**") }
		val signature = signatureOf(declaration.text.let { if (comment == null) it else it.removePrefix(comment.text) })
		if (signature.isEmpty()) return null
		val doc = comment?.text.orEmpty().removePrefix("/**").removeSuffix("*/").lines().joinToString("\n") { it.trim().removePrefix("*").trim() }.trim()
		val highlighted = if (declaration is KtElement) highlightedKotlin(element.project, signature)
		else HtmlSyntaxInfoUtil.appendHighlightedByLexerAndEncodedAsHtmlCodeSnippet(StringBuilder(), element.project, declaration.language, signature, 1f)
		return DocumentationResult.documentation("<pre>$highlighted</pre>" + if (doc.isEmpty()) "" else "<p>${kdocHtml(doc)}</p>")
	}
}

/**
 * The [signature] of a Kotlin declaration with the colors of the editor by meaning: a type, a type parameter, a function and a parameter each get their own, which
 * the lexer alone can't tell apart. The signature is parsed on its own, so a name in a type position is a type parameter when the signature declares it and a class
 * otherwise.
 */
internal fun highlightedKotlin(project: Project, signature: String): String {
	val file = KtPsiFactory(project, markGenerated = false).createFile("signature.kt", signature)
	val typeParameters = PsiTreeUtil.findChildrenOfType(file, KtTypeParameter::class.java).mapTo(mutableSetOf()) { it.name }
	return SyntaxTraverser.psiTraverser(file).filter { it.firstChild == null }.fold(StringBuilder()) { html, leaf ->
		val key = leafKey(leaf, typeParameters)
		if (key == null) html.append(leaf.text.escaped()) else HtmlSyntaxInfoUtil.appendStyledSpan(html, key, leaf.text.escaped(), 1f)
	}.toString()
}

private fun leafKey(leaf: PsiElement, typeParameters: Set<String?>): TextAttributesKey? {
	val type = leaf.node.elementType
	if (type != KtTokens.IDENTIFIER) return KotlinHighlightingColors.KEYWORD.takeIf { type in KtTokens.KEYWORDS || type in KtTokens.SOFT_KEYWORDS || type in KtTokens.MODIFIER_KEYWORDS }
	return when (val parent = leaf.parent) {
		is KtNameReferenceExpression -> when {
			parent.parent !is KtUserType -> null
			parent.text in typeParameters -> KotlinHighlightingColors.TYPE_PARAMETER
			else -> KotlinHighlightingColors.CLASS
		}
		is KtNamedFunction -> KotlinHighlightingColors.FUNCTION_DECLARATION
		is KtParameter -> KotlinHighlightingColors.PARAMETER
		is KtTypeParameter -> KotlinHighlightingColors.TYPE_PARAMETER
		is KtProperty -> KotlinHighlightingColors.INSTANCE_PROPERTY
		is KtClassOrObject -> KotlinHighlightingColors.CLASS
		else -> null
	}
}

private val SOURCE_EXTENSIONS = setOf("kt", "java")

private val KDOC_LINK = Regex("\\[([^\\[\\]]+)]")
private val KDOC_TAG = Regex("^@(\\w+)\\s*")

/** The doc comment as HTML: a `[name]` link is code and a block tag (`@param`, `@return`) starts its own line, in bold. */
internal fun kdocHtml(doc: String) = doc.lines().joinToString("<br>") { line ->
	val tag = KDOC_TAG.find(line)
	val text = KDOC_LINK.replace((if (tag == null) line else line.substring(tag.range.last + 1)).escaped()) { "<code>${it.groupValues[1]}</code>" }
	if (tag == null) text else "<b>@${tag.groupValues[1]}</b> $text"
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
