package io.github.ayfri.lithe.intellij

import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.testFramework.junit5.TestApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@TestApplication
class LitheColorsTest {
	private val tokens = LitheSemanticTokens()

	@Test
	fun theTypeAndTheModifierOfLitheAreDeclaredToTheServer() {
		assertTrue("component" in tokens.tokenTypes)
		assertTrue("reactive" in tokens.tokenModifiers)
		assertTrue("variable" in tokens.tokenTypes && "declaration" in tokens.tokenModifiers)
	}

	@Test
	fun aComponentHasItsOwnColor() {
		assertSame(LitheColors.COMPONENT, tokens.getTextAttributesKey("component", emptyList()))
	}

	@Test
	fun aComponentHasTheColorOfAComposeCall() {
		assertSame(LitheColors.COMPOSABLE_CALL, LitheColors.COMPONENT.fallbackAttributeKey)
		assertEquals("IntelliJComposableCallTextAttributes", LitheColors.COMPOSABLE_CALL.externalName)
	}

	@Test
	fun aValueThePageFollowsHasTheColorOfItsKindWithABackground() {
		assertSame(LitheColors.REACTIVE_VARIABLE, tokens.getTextAttributesKey("variable", listOf("reactive")))
		assertSame(LitheColors.REACTIVE_VARIABLE, tokens.getTextAttributesKey("variable", listOf("declaration", "reactive")))
		assertSame(LitheColors.REACTIVE_PROPERTY, tokens.getTextAttributesKey("property", listOf("reactive")))
		assertSame(LitheColors.REACTIVE_PARAMETER, tokens.getTextAttributesKey("parameter", listOf("reactive")))
		assertNotSame(LitheColors.REACTIVE_VARIABLE, tokens.getTextAttributesKey("variable", emptyList()))
	}

	@Test
	fun theOtherTokensKeepTheColorsOfTheIde() {
		for (type in listOf("keyword", "string", "comment", "number", "function", "class", "operator")) {
			assertNotNull(tokens.getTextAttributesKey(type, emptyList()), type)
		}
	}

	@Test
	fun everySchemeColorsTheBackgroundOfWhatThePageFollows() {
		val schemes = EditorColorsManager.getInstance()
		val keys: List<TextAttributesKey> = listOf(LitheColors.REACTIVE_VARIABLE, LitheColors.REACTIVE_PROPERTY, LitheColors.REACTIVE_PARAMETER)
		for (name in listOf("Default", "Darcula")) {
			val scheme = schemes.getScheme(name)!!
			for (key in keys) assertNotNull(scheme.getAttributes(key).backgroundColor, "$name: ${key.externalName}")
		}
	}
}
