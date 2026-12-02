package io.github.ayfri.lithe.intellij

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler
import com.intellij.application.options.CodeStyle
import com.intellij.lang.Language
import com.intellij.lang.documentation.DocumentationMarkup
import com.intellij.markdown.utils.doc.DocMarkdownToHtmlConverter
import com.intellij.model.Pointer
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.testFramework.LightVirtualFile
import com.intellij.openapi.editor.richcopy.HtmlSyntaxInfoUtil
import com.intellij.openapi.project.Project
import com.intellij.platform.backend.documentation.DocumentationLinkHandler
import com.intellij.platform.backend.documentation.DocumentationResult
import com.intellij.platform.backend.documentation.LinkResolveResult
import com.intellij.platform.backend.documentation.DocumentationTarget
import com.intellij.platform.backend.documentation.DocumentationTargetProvider
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.pom.Navigatable
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.SmartPointerManager
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.util.PsiTreeUtil
import org.eclipse.lsp4j.Position
import com.intellij.psi.PsiNameIdentifierOwner
import org.jetbrains.kotlin.analysis.api.expressions.expressionType
import org.jetbrains.kotlin.analysis.api.expressions.returnType
import org.jetbrains.kotlin.psi.KtDeclarationWithReturnType
import org.jetbrains.kotlin.analysis.api.renderer.render
import org.jetbrains.kotlin.analysis.api.renderer.types.impl.KaTypeRendererForSource
import org.jetbrains.kotlin.analysis.api.session.analyze
import org.jetbrains.kotlin.analysis.api.types.KaErrorType
import org.jetbrains.kotlin.idea.highlighter.KotlinHighlightingColors
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtAnnotated
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtCallExpression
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
import kotlin.math.abs

/** The suffix of the Kotlin files of the components, which hover and go to declaration never answer with: the server covers the `.lithe` file itself. */
private const val GENERATED = ".lithe.kt"

/**
 * What the Kotlin plugin resolves the Kotlin at [offset] of a `.lithe` file to, or null where there is none or where the component declares it itself. A
 * declaration of another component is in its own generated file, which the server covers too.
 */
internal fun kotlinTarget(file: PsiFile, offset: Int): PsiElement? {
	val snapshot = kotlinSnapshot(file) ?: return null
	val resolved = snapshot.file.findReferenceAt(generatedName(file, snapshot, offset) ?: return null)?.resolve() ?: return null
	return resolved.takeUnless { it.containingFile?.name?.endsWith(GENERATED) == true }
}

private val NAME = Regex("[A-Za-z_]\\w*")

/**
 * The offset in the Kotlin of [snapshot] of the name at [offset] of [file], the same name in both. Where the compiler writes an expression again with other
 * spaces, the place the map gives can be a few characters off, on a space next to the name, so the name is looked for around it; null without it.
 */
private fun generatedName(file: PsiFile, snapshot: KotlinSnapshot, offset: Int): Int? {
	val text = file.viewProvider.document?.charsSequence ?: return null
	val name = NAME.findAll(text, maxOf(0, offset - 64)).firstOrNull { offset in it.range.first..it.range.last + 1 }?.value ?: return null
	val at = snapshot.mapping.generated(offset) ?: return null
	val code = snapshot.mapping.code
	return NAME.findAll(code, maxOf(0, at - 64)).takeWhile { it.range.first <= at + 8 }
		.filter { it.value == name && abs(it.range.first - at) <= name.length + 8 }.minByOrNull { abs(it.range.first - at) }?.range?.first
}

/**
 * The name at [offset] and its type, for what has no declaration to show elsewhere: a value the component declares, whose name gives the type of the declaration
 * (`val label by derived { }` is a `String`, not the `Unit` of its statement), or an expression such as the implicit `it` of a lambda.
 */
private fun kotlinType(file: PsiFile, offset: Int): Pair<String, String>? {
	val snapshot = kotlinSnapshot(file) ?: return null
	val leaf = snapshot.file.findElementAt(generatedName(file, snapshot, offset) ?: return null) ?: return null
	/** The name of a function, declared or called, has no type of its own: its return type would read as the type of a value (`add: Unit`). */
	if (leaf.parent is KtNamedFunction || (leaf.parent?.parent as? KtCallExpression)?.calleeExpression == leaf.parent) return null
	val declaration = (leaf.parent as? KtDeclarationWithReturnType)?.takeIf { (it as? PsiNameIdentifierOwner)?.nameIdentifier == leaf }
	val expression = PsiTreeUtil.getParentOfType(leaf, KtExpression::class.java, false)
	/** An error type renders as the name it was looked up by, which is no type to show. */
	val type = when {
		declaration != null -> analyze(declaration) { declaration.returnType.takeUnless { it is KaErrorType }?.render(KaTypeRendererForSource.WITH_SHORT_NAMES, Variance.INVARIANT) }
		expression != null -> analyze(expression) { expression.expressionType?.takeUnless { it is KaErrorType }?.render(KaTypeRendererForSource.WITH_SHORT_NAMES, Variance.INVARIANT) }
		else -> null
	} ?: return null
	return leaf.text to type
}

/** The hover of the server at [offset], without its guesses about the libraries (see `lithe/hover`): the name it is about and its Markdown. */
private fun serverHover(file: PsiFile, offset: Int): Pair<String, String>? {
	val virtual = file.virtualFile ?: return null
	val document = file.viewProvider.document ?: return null
	val client = LspClientManager.getInstance(file.project).getClients(LitheLspIntegrationProvider::class.java).firstOrNull() ?: return null
	val line = document.getLineNumber(offset)
	val params = LitheHoverParams(client.getDocumentIdentifier(virtual), Position(line, offset - document.getLineStartOffset(line)))
	val hover = client.sendRequestSync(LspClient.DEFAULT_REQUEST_TIMEOUT_MS) { (it as LitheServer).litheHover(params) } ?: return null
	val markdown = hover.contents?.right?.value?.takeIf { it.isNotBlank() } ?: return null
	val name = hover.range?.let { range ->
		document.text.substring(document.getLineStartOffset(range.start.line) + range.start.character, document.getLineStartOffset(range.end.line) + range.end.character)
	}
	return name.orEmpty() to markdown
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
 * The hover of a `.lithe` file where the Kotlin plugin is, in place of the one of the protocol (see [LitheCustomization.hoverCustomizer]), which is always a page
 * of its own: this one puts the Kotlin and the text of the server on one page. A symbol the Kotlin plugin resolves in a library or a `.kt` file shows its
 * declaration and its doc comment, then MDN for a browser API. What the component declares shows the text of the server, after the type Kotlin infers for it
 * when that text doesn't write one.
 *
 * The page the Kotlin plugin shows in a `.kt` file isn't reachable: its target is internal to the Kotlin plugin and `psiDocumentationTargets` is internal API,
 * which the Plugin Verifier refuses. So the page is built here, with the markup of the IDE (`definition`, `content`, `sections`) that its own pages use.
 */
internal class KotlinDocumentationProvider : DocumentationTargetProvider {
	override fun documentationTargets(file: PsiFile, offset: Int): List<DocumentationTarget> {
		if (file.virtualFile?.extension != "lithe") return emptyList()
		val server = serverHover(file, offset)
		val declaration = kotlinTarget(file, offset)
		val type = if (declaration != null) null else kotlinType(file, offset)?.takeUnless { (name) -> server?.second?.contains("$name: ") == true }
		val name = (declaration as? PsiNamedElement)?.name ?: server?.first ?: type?.first ?: return emptyList()
		/** Written as a declaration, which parses as Kotlin: `todo: Todo` alone has no type to color or link. */
		val markdown = listOfNotNull(type?.let { (name, type) -> "```kotlin\nval $name: $type\n```" }, server?.second).joinToString("\n\n")
		return listOf(LitheHoverTarget(file.project, name, declaration, markdown, kotlinSnapshot(file)?.file))
	}
}

/** The scheme of a link to a type of a Kotlin code block, which [KotlinTypeLinks] opens: `lithe-type:Derived`. */
private const val TYPE_LINK = "lithe-type:"

/**
 * Opens the page of the type a link of a Kotlin code block names, as a click on a type of a signature does in a hover of the Kotlin plugin. The page is built anew
 * from its pointer, so the name is resolved again: where the declaration of the page is, for its signature, then in the Kotlin of the component, for the code
 * blocks of the server. Registered in `lithe-kotlin.xml`.
 */
internal class KotlinTypeLinks : DocumentationLinkHandler {
	override fun resolveLink(target: DocumentationTarget, url: String): LinkResolveResult? {
		if (target !is LitheHoverTarget || !url.startsWith(TYPE_LINK)) return null
		val name = url.removePrefix(TYPE_LINK)
		val resolved = listOfNotNull(target.declaration?.navigationElement, target.context).firstNotNullOfOrNull { resolvedType(name, it) } ?: return null
		return LinkResolveResult.resolvedTarget(LitheHoverTarget(resolved.project, name, resolved, "", null))
	}
}

/** The declaration the type [name] stands for where [context] is: the signature it is part of, or the Kotlin of a component. */
private fun resolvedType(name: String, context: PsiElement): PsiElement? {
	val fragment = KtPsiFactory(context.project).createTypeCodeFragment(name, context)
	val type = fragment.getContentElement()?.typeElement as? KtUserType ?: return null
	return type.referenceExpression?.references?.firstNotNullOfOrNull { it.resolve() }
}

/**
 * A page of the hover: the [declaration] Kotlin resolves, whose signature links its types where it is declared, then the [markdown] of the server, whose Kotlin
 * code blocks link theirs where [context] is, the Kotlin of the component. That Kotlin lives in memory and has no smart pointer, so the pointer holds it as it is.
 */
internal class LitheHoverTarget(
	private val project: Project,
	private val name: String,
	val declaration: PsiElement?,
	private val markdown: String,
	val context: PsiElement?,
) : DocumentationTarget {
	override fun createPointer(): Pointer<LitheHoverTarget> {
		val pointer = declaration?.let(SmartPointerManager::createPointer)
		return Pointer { LitheHoverTarget(project, name, pointer?.let { it.element ?: return@Pointer null }, markdown, context) }
	}

	/** Only a file of the sources has a name worth showing: the metadata of the standard library (`01_collections.knm`) or a class file names nothing the user knows. */
	override fun computePresentation() = TargetPresentation.builder(name)
		.icon(declaration?.getIcon(0) ?: LitheFileType.icon)
		.locationText(declaration?.containingFile?.takeIf { it.virtualFile?.extension in SOURCE_EXTENSIONS }?.name)
		.presentation()

	override val navigatable get() = declaration as? Navigatable

	override fun computeDocumentation(): DocumentationResult? {
		val html = buildString {
			declaration?.let { append(declarationHtml(project, it)) }
			if (markdown.isNotEmpty()) append(DocumentationMarkup.CONTENT_START, markdownHtml(project, markdown, context), DocumentationMarkup.CONTENT_END)
		}
		return if (html.isEmpty()) null else DocumentationResult.documentation(html)
	}
}

private val CODE_BLOCK = Regex("```(\\w*)\\n(.*?)\\n?```", RegexOption.DOT_MATCHES_ALL)

/**
 * [text], Markdown, as HTML, each code block colored here rather than by the converter of the IDE, which colors by the lexer alone and names a language only as
 * the IDE writes it (`CSS`, not `css`). A tab becomes the spaces of the tab size of `.lithe` files, since the HTML of a hover draws it 8 columns wide.
 */
private fun markdownHtml(project: Project, text: String, context: PsiElement?): String {
	val markdown = text.replace("\t", " ".repeat(CodeStyle.getProjectOrDefaultSettings(project).getTabSize(LitheFileType)))
	val html = StringBuilder()
	var last = 0
	for (block in CODE_BLOCK.findAll(markdown)) {
		html.append(DocMarkdownToHtmlConverter.convert(project, markdown.substring(last, block.range.first)))
		html.append("<pre><code>", highlightedCode(project, block.groupValues[1], block.groupValues[2], context), "</code></pre>")
		last = block.range.last + 1
	}
	return html.append(DocMarkdownToHtmlConverter.convert(project, markdown.substring(last))).toString()
}

/**
 * [code] of the [language] of a code block: `html` and `lithe` are the markup of a component in the docs of Lithe and the hovers of its server, which the
 * grammar of Lithe colors, `kotlin` gets the colors by meaning and the links of [highlightedKotlin], and any other the lexer of its language.
 */
private fun highlightedCode(project: Project, language: String, code: String, context: PsiElement?): String = when (language.lowercase()) {
	"html", "lithe" -> highlightedLithe(project, code)
	"kotlin", "kt" -> highlightedKotlin(project, code, context)
	else -> Language.getRegisteredLanguages().firstOrNull { it.id.equals(language, ignoreCase = true) }
		?.let { HtmlSyntaxInfoUtil.appendHighlightedByLexerAndEncodedAsHtmlCodeSnippet(StringBuilder(), project, it, code, 1f).toString() } ?: code.escaped()
}

/**
 * [code] colored as the editor colors a `.lithe` file without its server: the grammar of the extension through the TextMate highlighter, which a file named
 * `.lithe` picks. A `.lithe` file has no language of its own, so the converter of the IDE can't do it.
 */
internal fun highlightedLithe(project: Project, code: String): String {
	val file = LightVirtualFile("snippet.lithe", code)
	val highlighter = SyntaxHighlighterFactory.getSyntaxHighlighter(file.fileType, project, file) ?: return code.escaped()
	val scheme = EditorColorsManager.getInstance().globalScheme
	val lexer = highlighter.highlightingLexer.apply { start(code) }
	return buildString {
		while (true) {
			val token = lexer.tokenType ?: break
			val text = code.substring(lexer.tokenStart, lexer.tokenEnd).escaped()
			/** A parameter of the grammar gets the color the editor gives the one of the server, see [LitheColors.PARAMETER]. */
			val keys = highlighter.getTokenHighlights(token).map { if (it == DefaultLanguageHighlighterColors.PARAMETER) LitheColors.PARAMETER else it }
			val attributes = keys.mapNotNull(scheme::getAttributes).fold(TextAttributes(), TextAttributes::merge)
			if (attributes.isEmpty) append(text) else HtmlSyntaxInfoUtil.appendStyledSpan(this, attributes, text, 1f)
			lexer.advance()
		}
	}
}

/** A symbol of a library resolves to decompiled code, which keeps no doc comment: the sources the IDE attached are behind its navigation element. */
private fun declarationHtml(project: Project, element: PsiElement): String {
	val declaration = element.navigationElement
	val comment = PsiTreeUtil.getChildOfType(declaration, PsiComment::class.java)?.takeIf { it.text.startsWith("/**") }
	/** The annotations go too: a declaration of the standard library for JS starts with `@JsExport.Ignore` on a line of its own, which is no signature. */
	val start = declaration.textRange.startOffset
	val removed = listOfNotNull(comment) + (declaration as? KtAnnotated)?.annotationEntries.orEmpty()
	val text = removed.sortedByDescending { it.textRange.startOffset }
		.fold(declaration.text) { text, element -> text.removeRange(element.textRange.startOffset - start, element.textRange.endOffset - start) }
	val signature = signatureOf(text)
	if (signature.isEmpty()) return ""
	val highlighted = if (declaration is KtElement) highlightedKotlin(project, signature, declaration)
	else HtmlSyntaxInfoUtil.appendHighlightedByLexerAndEncodedAsHtmlCodeSnippet(StringBuilder(), project, declaration.language, signature, 1f)
	return DocumentationMarkup.DEFINITION_START + highlighted + DocumentationMarkup.DEFINITION_END + (comment?.let { kdocHtml(project, it.text, declaration) } ?: "")
}

/**
 * [code], Kotlin, with the colors of the editor: the lexer's for every token, and by meaning on top, which the lexer alone can't tell apart: a type, a type
 * parameter, a function, a parameter, an annotation, and the `prop` of Lithe. The code is parsed on its own, so a name in a type position is a type parameter
 * when the code declares it and a class otherwise. A type that resolves where [context] is links to its page (see [KotlinTypeLinks]).
 */
internal fun highlightedKotlin(project: Project, code: String, context: PsiElement? = null): String {
	val file = KtPsiFactory(project, markGenerated = false).createFile("snippet.kt", code)
	val typeParameters = PsiTreeUtil.findChildrenOfType(file, KtTypeParameter::class.java).mapTo(mutableSetOf()) { it.name }
	val lexical = SyntaxHighlighterFactory.getSyntaxHighlighter(file.language, project, null)
	val scheme = EditorColorsManager.getInstance().globalScheme
	return SyntaxTraverser.psiTraverser(file).filter { it.firstChild == null }.fold(StringBuilder()) { html, leaf ->
		val text = leaf.text.escaped()
		val keys = leafKey(leaf, typeParameters)?.let { arrayOf(it) } ?: lexical.getTokenHighlights(leaf.node.elementType)
		val attributes = keys.mapNotNull(scheme::getAttributes).fold(TextAttributes(), TextAttributes::merge)
		val linked = context != null && leaf.parent is KtNameReferenceExpression && leaf.parent.parent is KtUserType && leaf.text !in typeParameters
			&& resolvedType(leaf.text, context) != null
		if (linked) html.append("<a href=\"$TYPE_LINK${leaf.text}\">")
		if (attributes.isEmpty) html.append(text) else HtmlSyntaxInfoUtil.appendStyledSpan(html, attributes, text, 1f)
		if (linked) html.append("</a>")
		html
	}.toString()
}

private fun leafKey(leaf: PsiElement, typeParameters: Set<String?>): TextAttributesKey? {
	val type = leaf.node.elementType
	/** The `@` and the name of an annotation (`@Markup`), not its arguments, which keep their own colors. */
	val annotation = PsiTreeUtil.getParentOfType(leaf, KtAnnotationEntry::class.java)
	if (annotation != null && (type == KtTokens.AT || PsiTreeUtil.isAncestor(annotation.calleeExpression, leaf, false))) return KotlinHighlightingColors.ANNOTATION
	if (type != KtTokens.IDENTIFIER) return KotlinHighlightingColors.KEYWORD.takeIf { type in KtTokens.KEYWORDS || type in KtTokens.SOFT_KEYWORDS || type in KtTokens.MODIFIER_KEYWORDS }
	/** `prop val title: String` parses as the name `prop` before a declaration: it is the keyword of Lithe for a prop. */
	if (leaf.text == "prop" && PsiTreeUtil.nextVisibleLeaf(leaf)?.node?.elementType.let { it == KtTokens.VAL_KEYWORD || it == KtTokens.VAR_KEYWORD }) {
		return KotlinHighlightingColors.KEYWORD
	}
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

/** A `[name]` link of KDoc, which the Markdown of the IDE would leave as text with its brackets: a link with a target (`[text](url)`) stays one. */
private val KDOC_LINK = Regex("\\[([^\\[\\]]+)](?![(\\[])")
private val KDOC_TAG = Regex("^@(\\w+)\\s*(.*)")

/** The title of the section of each block tag, the ones of the pages of the Kotlin plugin. */
private val SECTIONS = mapOf(
	"param" to "Params:", "property" to "Properties:", "receiver" to "Receiver:", "return" to "Returns:", "throws" to "Throws:", "exception" to "Throws:",
	"sample" to "Samples:", "see" to "See Also:", "since" to "Since:", "author" to "Authors:", "constructor" to "Constructor:",
)

/** The block tags whose first word is the name of what they describe. */
private val NAMED_TAGS = setOf("param", "property", "throws", "exception")

/**
 * The doc comment [comment] as the content and the sections of a page of the IDE: the text before the block tags is Markdown, and each tag (`@param`,
 * `@return`, `@sample`) joins the section of its kind, a line of its own that the text after it continues.
 */
internal fun kdocHtml(project: Project, comment: String, context: PsiElement? = null): String {
	val lines = comment.removePrefix("/**").removeSuffix("*/").lines().map { it.trim().removePrefix("*").removePrefix(" ") }
	val body = lines.takeWhile { !it.startsWith("@") }
	val tags = lines.drop(body.size).fold(mutableListOf<Pair<String, String>>()) { tags, line ->
		val tag = KDOC_TAG.find(line)
		if (tag != null) tags += tag.groupValues[1] to tag.groupValues[2] else if (tags.isNotEmpty()) tags[tags.lastIndex] = tags.last().let { it.first to "${it.second}\n$line" }
		tags
	}
	val text = body.joinToString("\n").trim()
	val sections = tags.groupBy({ (tag) -> SECTIONS[tag] ?: "${tag.replaceFirstChar(Char::uppercase)}:" }) { (tag, value) -> tagHtml(project, tag, value.trim(), context) }
	return buildString {
		if (text.isNotEmpty()) append(DocumentationMarkup.CONTENT_START, kdocMarkdown(project, text, context), DocumentationMarkup.CONTENT_END)
		if (sections.isEmpty()) return@buildString
		append(DocumentationMarkup.SECTIONS_START)
		for ((title, values) in sections) {
			append(DocumentationMarkup.SECTION_HEADER_START, title, DocumentationMarkup.SECTION_SEPARATOR, values.joinToString("") { "<p>$it" }, DocumentationMarkup.SECTION_END)
		}
		append(DocumentationMarkup.SECTIONS_END)
	}
}

private fun tagHtml(project: Project, tag: String, value: String, context: PsiElement?): String = when (tag) {
	in NAMED_TAGS -> value.split(Regex("\\s+"), limit = 2).let { "<code>${it[0].escaped()}</code>" + if (it.size > 1) " - ${kdocMarkdown(project, it[1], context)}" else "" }
	"sample", "see" -> "<code>${value.removeSurrounding("[", "]").escaped()}</code>"
	else -> kdocMarkdown(project, value, context)
}

/** KDoc Markdown as HTML, its `[name]` links as code, without the paragraph the converter wraps a single line in so a section keeps it on its line. */
private fun kdocMarkdown(project: Project, markdown: String, context: PsiElement?) =
	markdownHtml(project, KDOC_LINK.replace(markdown) { "`${it.groupValues[1]}`" }, context).trim().let {
		if (it.startsWith("<p>") && it.indexOf("<p>", 1) < 0) it.removePrefix("<p>").removeSuffix("</p>") else it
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
