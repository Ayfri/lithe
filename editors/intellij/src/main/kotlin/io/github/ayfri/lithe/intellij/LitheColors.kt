package io.github.ayfri.lithe.intellij

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.extensions.PluginId
import com.intellij.platform.lsp.api.customization.LspCustomization
import com.intellij.platform.lsp.api.customization.LspHoverDisabled
import com.intellij.platform.lsp.api.customization.LspHoverSupport
import com.intellij.platform.lsp.api.customization.LspSemanticTokensSupport

/**
 * The colors of the tokens the server sends that the standard ones can't say: a component in a tag, and a value the page follows. The first falls back to the
 * color of a call of a Compose component. The others fall back to the color of their kind and add a background, which `colorSchemes/` gives in each scheme, since
 * a token has one attribute key and that key can't be a color of the editor plus a background.
 */
object LitheColors {
	/**
	 * The key of the Compose plugin of the IDE for a `@Composable` call, found by its name since the plugin may be absent, with the fallback it declares. A color
	 * scheme that sets it, the user's included, colors a Lithe component the same way as a Compose one.
	 */
	val COMPOSABLE_CALL = TextAttributesKey.createTextAttributesKey("IntelliJComposableCallTextAttributes", DefaultLanguageHighlighterColors.FUNCTION_CALL)
	val COMPONENT = TextAttributesKey.createTextAttributesKey("LITHE_COMPONENT", COMPOSABLE_CALL)
	/**
	 * The key of the Kotlin plugin for a parameter, by its name the same way: the generic one of the IDE, which a token of the protocol and a scope of TextMate
	 * get, has no color in most schemes, where a Kotlin parameter has one. A parameter of a lambda of the script and the `key` of a `@for` take it.
	 */
	val PARAMETER = TextAttributesKey.createTextAttributesKey("KOTLIN_PARAMETER", DefaultLanguageHighlighterColors.PARAMETER)
	val REACTIVE_VARIABLE = TextAttributesKey.createTextAttributesKey("LITHE_REACTIVE_VARIABLE", DefaultLanguageHighlighterColors.LOCAL_VARIABLE)
	val REACTIVE_PROPERTY = TextAttributesKey.createTextAttributesKey("LITHE_REACTIVE_PROPERTY", DefaultLanguageHighlighterColors.INSTANCE_FIELD)
	val REACTIVE_PARAMETER = TextAttributesKey.createTextAttributesKey("LITHE_REACTIVE_PARAMETER", DefaultLanguageHighlighterColors.PARAMETER)
}

/** The token type of the server for a component, which the VS Code extension declares the same way, and its modifier for what the page follows. */
private const val COMPONENT = "component"
private const val REACTIVE = "reactive"

/** The attribute keys of the tokens of the server: [LitheColors] for its own, the IDE's for the standard ones. */
internal class LitheSemanticTokens : LspSemanticTokensSupport() {
	override val tokenTypes get() = super.tokenTypes + COMPONENT

	override val tokenModifiers get() = super.tokenModifiers + REACTIVE

	override fun getTextAttributesKey(tokenType: String, modifiers: List<String>): TextAttributesKey? = when {
		tokenType == COMPONENT -> LitheColors.COMPONENT
		REACTIVE in modifiers -> when (tokenType) {
			"property" -> LitheColors.REACTIVE_PROPERTY
			"parameter" -> LitheColors.REACTIVE_PARAMETER
			else -> LitheColors.REACTIVE_VARIABLE
		}
		tokenType == "parameter" -> LitheColors.PARAMETER
		else -> super.getTextAttributesKey(tokenType, modifiers)
	}
}

internal class LitheCustomization : LspCustomization() {
	override val semanticTokensCustomizer = LitheSemanticTokens()

	/** Where the Kotlin plugin is, [KotlinDocumentationProvider] shows the hover of the server on the same page as the Kotlin, so this one would be a second. */
	override val hoverCustomizer = if (hasKotlinPlugin()) LspHoverDisabled else LspHoverSupport()
}

/** Whether the Kotlin plugin is there, which `lithe-kotlin.xml` needs: the Kotlin analysis and the hover of the plugin. */
internal fun hasKotlinPlugin() = PluginManagerCore.isLoaded(PluginId.getId("org.jetbrains.kotlin"))
