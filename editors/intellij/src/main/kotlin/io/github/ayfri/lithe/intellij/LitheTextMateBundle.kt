package io.github.ayfri.lithe.intellij

import org.jetbrains.plugins.textmate.api.TextMateBundleProvider

/**
 * The grammar of `.lithe` files, the one of the VS Code extension, which supplies the file type as well: the bundle declares the language and its extension.
 * The grammar embeds the Kotlin, HTML and SCSS bundles the IDE ships.
 */
internal class LitheTextMateBundleProvider : TextMateBundleProvider {
	override fun getBundles() = listOf(TextMateBundleProvider.PluginBundle("Lithe", pluginPath.resolve("textmate/lithe")))
}
