package io.github.ayfri.lithe.intellij

import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.util.IconLoader
import org.jetbrains.plugins.textmate.TextMateBackedFileType
import javax.swing.Icon

/**
 * The type the extension `.lithe` belongs to. The Marketplace suggests a plugin for an extension that the plugin declares as a file type, which the grammar
 * bundle alone doesn't do, and the icon is the one of this type. [TextMateBackedFileType] tells the TextMate plugin to replace this type, for a file its bundle
 * knows, with its own type: that is what highlights, comments and indents the file, so the type of a `.lithe` file in the editor is `textmate`.
 */
object LitheFileType : FileType, TextMateBackedFileType {
	private val icon = IconLoader.getIcon("/icons/lithe.svg", LitheFileType::class.java)

	override fun getName() = "Lithe"

	override fun getDescription() = "Lithe component"

	override fun getDefaultExtension() = "lithe"

	override fun getIcon(): Icon = icon

	override fun isBinary() = false
}
