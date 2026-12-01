package io.github.ayfri.lithe.intellij

import com.intellij.ide.actions.CreateFileFromTemplateAction
import com.intellij.ide.actions.CreateFileFromTemplateDialog
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.InputValidatorEx
import com.intellij.psi.PsiDirectory

internal const val COMPONENT_TEMPLATE = "Lithe Component"

/** The file name is the name of the component and a tag with an uppercase letter is a component, so a name is a Kotlin identifier that starts with one. */
internal fun isComponentName(name: String) = COMPONENT_NAME.matches(name)

private val COMPONENT_NAME = Regex("[A-Z][A-Za-z0-9_]*")

/** **New | Lithe Component**: a file of the template `Lithe Component` in the folder, named by the user. */
internal class NewLitheComponentAction : CreateFileFromTemplateAction("Lithe Component", "Create a Lithe component", LitheFileType.icon), DumbAware {
	override fun buildDialog(project: Project, directory: PsiDirectory, builder: CreateFileFromTemplateDialog.Builder) {
		builder.setTitle("New Lithe Component").setValidator(object : InputValidatorEx {
			override fun checkInput(inputString: String) = isComponentName(inputString)

			override fun canClose(inputString: String) = isComponentName(inputString)

			override fun getErrorText(inputString: String) = if (isComponentName(inputString)) null else "A component name is an identifier that starts with an uppercase letter."
		}).addKind("Component", LitheFileType.icon, COMPONENT_TEMPLATE)
	}

	override fun getActionName(directory: PsiDirectory?, newName: String, templateName: String?) = "Create Lithe component $newName"
}
