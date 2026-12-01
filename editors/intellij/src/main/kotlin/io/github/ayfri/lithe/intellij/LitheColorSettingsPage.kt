package io.github.ayfri.lithe.intellij

import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.PlainSyntaxHighlighter
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage

/** The page of **Settings | Editor | Color Scheme** for the colors of [LitheColors]. */
internal class LitheColorSettingsPage : ColorSettingsPage {
	override fun getDisplayName() = "Lithe"

	override fun getIcon() = LitheFileType.icon

	override fun getAttributeDescriptors() = arrayOf(
		AttributesDescriptor("Component", LitheColors.COMPONENT),
		AttributesDescriptor("State and derived value", LitheColors.REACTIVE_VARIABLE),
		AttributesDescriptor("Prop", LitheColors.REACTIVE_PROPERTY),
		AttributesDescriptor("Parameter the page follows", LitheColors.REACTIVE_PARAMETER),
	)

	override fun getColorDescriptors(): Array<ColorDescriptor> = ColorDescriptor.EMPTY_ARRAY

	override fun getHighlighter() = PlainSyntaxHighlighter()

	override fun getDemoText() = """
		<script kotlin>
			prop val <prop>step</prop>: Int = 1
			var <value>count</value> by state(0)
		</script>

		<<component>Button</component> @click={<value>count</value> += <prop>step</prop>}>{<value>count</value>}</<component>Button</component>>
	""".trimIndent()

	override fun getAdditionalHighlightingTagToDescriptorMap(): Map<String, TextAttributesKey> = mapOf(
		"component" to LitheColors.COMPONENT,
		"value" to LitheColors.REACTIVE_VARIABLE,
		"prop" to LitheColors.REACTIVE_PROPERTY,
		"parameter" to LitheColors.REACTIVE_PARAMETER,
	)
}
