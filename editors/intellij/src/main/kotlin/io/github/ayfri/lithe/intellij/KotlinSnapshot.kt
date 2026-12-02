package io.github.ayfri.lithe.intellij

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.util.Key
import com.intellij.psi.PsiFile
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.platform.projectStructure.KotlinModuleDependentsProvider
import org.jetbrains.kotlin.analysis.api.projectStructure.KaModule
import org.jetbrains.kotlin.analysis.api.projectStructure.KaModuleProvider
import org.jetbrains.kotlin.analysis.api.projectStructure.contextModule
import org.jetbrains.kotlin.analysis.api.renderer.render
import org.jetbrains.kotlin.analysis.api.renderer.types.impl.KaTypeRendererForSource
import org.jetbrains.kotlin.analysis.api.types.KaErrorType
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.platform.isJs
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.types.Variance

/**
 * The Kotlin a `.lithe` file compiles to, as a file of the Kotlin plugin that lives in memory, with the module of the `.lithe` file as its context. The Kotlin
 * plugin then resolves it with the dependencies of that module, as a file next to the component, and re-analyzes it whenever the text changes, which a file
 * the build writes can't do: no sync, no file watcher, and a module of the Kotlin toolchain gets it as well as a Gradle one.
 */
internal class KotlinSnapshot(val stamp: Long, val mapping: KotlinMapping, val file: KtFile)

private val SNAPSHOT = Key.create<KotlinSnapshot>("lithe.kotlinSnapshot")

/**
 * The snapshot of [lithe] for the text of its document, kept on the document so it goes with it. A request that needs the server is made when the text changed, and
 * not from the event thread. With [text], the file as it would be with a placeholder where a name is being typed, which is never kept. Null outside a module,
 * where the server isn't running and for a file that doesn't compile.
 */
internal fun kotlinSnapshot(lithe: PsiFile, text: String? = null): KotlinSnapshot? {
	val virtual = lithe.virtualFile?.takeIf { it.extension == "lithe" } ?: return null
	val document = lithe.viewProvider.document ?: return null
	val stamp = document.modificationStamp
	if (text == null) document.getUserData(SNAPSHOT)?.takeIf { it.stamp == stamp }?.let { return it }
	val mapping = kotlinMap(lithe.project, virtual, text ?: document.text) ?: return null
	val snapshot = runReadActionBlocking {
		val file = KtPsiFactory(lithe.project, markGenerated = false).createFile("${virtual.nameWithoutExtension}.lithe.kt", mapping.code)
		file.contextModule = jsModule(KaModuleProvider.getInstance(lithe.project).module(lithe, null))
		KotlinSnapshot(stamp, mapping, file)
	}
	if (text == null) document.putUserData(SNAPSHOT, snapshot)
	return snapshot
}

/**
 * The module the Kotlin of the browser resolves in: [module] when it is a JS one, such as `jsMain`, or the JS module that refines it. A `.lithe` file of a
 * module of the Kotlin toolchain with `jvm` and `js` is in the common part of the module, which lacks the dependencies of the browser (`kotlin-browser`), so
 * the DOM types of the generated Kotlin wouldn't resolve there.
 */
private fun jsModule(module: KaModule): KaModule =
	if (module.targetPlatform.isJs()) module
	else KotlinModuleDependentsProvider.getInstance(module.project).getRefinementDependents(module).firstOrNull { it.targetPlatform.isJs() } ?: module

/** [type] as the code would write it, null for an error type, which renders as the name it was looked up by (`getValue`) and is no type to show. */
context(_: KaSession)
internal fun shownType(type: KaType?): String? =
	type?.takeUnless { it is KaErrorType }?.render(KaTypeRendererForSource.WITH_SHORT_NAMES, Variance.INVARIANT)
