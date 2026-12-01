package io.github.ayfri.lithe.intellij

import com.intellij.codeInsight.template.TemplateActionContext
import com.intellij.codeInsight.template.TemplateContextType

/**
 * The context of the live templates of `liveTemplates/Lithe.xml`: a file of the extension `lithe`. The type of such a file is the one of the TextMate plugin, and a
 * context can't tell it from another file of that type by anything but its name.
 */
internal class LitheTemplateContext : TemplateContextType("Lithe") {
	override fun isInContext(context: TemplateActionContext) = context.file.virtualFile?.extension == "lithe" || context.file.name.endsWith(".lithe")
}
