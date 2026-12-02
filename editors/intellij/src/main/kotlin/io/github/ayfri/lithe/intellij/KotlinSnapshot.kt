package io.github.ayfri.lithe.intellij

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.testFramework.LightVirtualFile
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.platform.projectStructure.KotlinModuleDependentsProvider
import org.jetbrains.kotlin.analysis.api.projectStructure.KaModule
import org.jetbrains.kotlin.analysis.api.projectStructure.KaModuleProvider
import org.jetbrains.kotlin.analysis.api.projectStructure.contextModule
import org.jetbrains.kotlin.analysis.api.renderer.render
import org.jetbrains.kotlin.analysis.api.renderer.types.impl.KaTypeRendererForSource
import org.jetbrains.kotlin.analysis.api.types.KaErrorType
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.idea.KotlinFileType
import org.jetbrains.kotlin.platform.TargetPlatform
import org.jetbrains.kotlin.platform.isJs
import org.jetbrains.kotlin.platform.jvm.isJvm
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.types.Variance
import kotlin.io.path.readText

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
		file.contextModule = platformModule(lithe, TargetPlatform::isJs)
		KotlinSnapshot(stamp, mapping, file)
	}
	if (text == null) {
		document.putUserData(SNAPSHOT, snapshot)
		/** A change of the file can change its header, which the other components see. */
		lithe.project.service<ComponentStubs>().changed(virtual)
	}
	return snapshot
}

/**
 * The module the Kotlin of [lithe] resolves in on the platform [on] tells: the module of the file when it is one of that platform, such as `jsMain`, or the
 * module of that platform that refines it. A `.lithe` file of a module of the Kotlin toolchain with `jvm` and `js` is in the common part of the module, which
 * lacks the dependencies of each platform (`kotlin-browser` for JS), so the DOM types of the generated Kotlin wouldn't resolve there.
 */
private fun platformModule(lithe: PsiFile, on: (TargetPlatform) -> Boolean): KaModule {
	val module = KaModuleProvider.getInstance(lithe.project).module(lithe, null)
	return if (on(module.targetPlatform)) module
	else KotlinModuleDependentsProvider.getInstance(module.project).getRefinementDependents(module).firstOrNull { on(it.targetPlatform) } ?: module
}

/**
 * The Kotlin the server wrote to [written] for a lens of [component], as a read-only file in memory analyzed in the module of the component on its platform
 * (`Counter.js.kt`, `Counter.jvm.kt`), so the Kotlin plugin colors it by meaning. Read from disk, since the VFS can still hold what the server wrote before.
 */
internal fun generatedKotlin(project: Project, written: VirtualFile, component: VirtualFile): VirtualFile = runReadActionBlocking {
	val copy = LightVirtualFile(written.name, KotlinFileType.INSTANCE, written.toNioPath().readText()).apply { isWritable = false }
	val manager = PsiManager.getInstance(project)
	val lithe = manager.findFile(component)
	val file = manager.findFile(copy) as? KtFile
	if (lithe != null && file != null) file.contextModule = platformModule(lithe, if (written.name.endsWith(".jvm.kt")) TargetPlatform::isJvm else TargetPlatform::isJs)
	copy
}

/** [type] as the code would write it, null for an error type, which renders as the name it was looked up by (`getValue`) and is no type to show. */
context(_: KaSession)
internal fun shownType(type: KaType?): String? =
	type?.takeUnless { it is KaErrorType }?.render(KaTypeRendererForSource.WITH_SHORT_NAMES, Variance.INVARIANT)
