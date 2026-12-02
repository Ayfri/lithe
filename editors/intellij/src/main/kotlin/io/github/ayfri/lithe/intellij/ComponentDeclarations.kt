package io.github.ayfri.lithe.intellij

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.openapi.application.writeAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.platform.analysisMessageBus
import org.jetbrains.kotlin.analysis.api.platform.modification.KotlinGlobalSourceOutOfBlockModificationEvent
import org.jetbrains.kotlin.analysis.api.platform.modification.KotlinModificationEvent
import org.jetbrains.kotlin.analysis.api.projectStructure.KaModule
import org.jetbrains.kotlin.analysis.api.projectStructure.KaSourceModule
import org.jetbrains.kotlin.analysis.api.resolve.extensions.KaResolveExtension
import org.jetbrains.kotlin.analysis.api.resolve.extensions.KaResolveExtensionFile
import org.jetbrains.kotlin.analysis.api.resolve.extensions.KaResolveExtensionNavigationTargetsProvider
import org.jetbrains.kotlin.analysis.api.resolve.extensions.KaResolveExtensionProvider
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.psi.KtElement
import java.net.URI
import java.nio.file.Path
import kotlin.time.Duration.Companion.milliseconds

/**
 * The headers of the components of the modules of the Kotlin toolchain, from `lithe/componentStubs`, which [ComponentDeclarations] declares to the Kotlin
 * plugin. The Kotlin of such a module is in no source folder, so without them a component is an unresolved reference wherever the IDE analyzes Kotlin: its
 * import in the Kotlin a lens opens, its call in a script. A Gradle module has none, its build writes the Kotlin to a source folder. Asked again a moment
 * after a `.lithe` file changes, off the read lock, since the declarations are read in the middle of an analysis.
 */
@Service(Service.Level.PROJECT)
internal class ComponentStubs(private val project: Project, scope: CoroutineScope) {
	/** The header of each component known, by its file. */
	@Volatile
	var stubs: Map<VirtualFile, ComponentStub> = emptyMap()
		private set

	/** Whether the server answered once: until then, a component of a module of the toolchain is unknown rather than missing. */
	@Volatile
	var ready = false
		private set

	private val changes = MutableSharedFlow<VirtualFile>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

	init {
		@OptIn(FlowPreview::class)
		scope.launch { changes.debounce(500.milliseconds).collectLatest(::refresh) }
	}

	/** Asks the server again for the project of [lithe], a moment after its last change. */
	fun changed(lithe: VirtualFile) {
		changes.tryEmit(lithe)
	}

	/**
	 * The answer covers the project of [lithe], its module and the ones it depends on. The Kotlin plugin drops what it analyzed when the headers change, and
	 * the open files are analyzed again, since the errors of a `.lithe` file don't follow the Kotlin plugin on their own.
	 */
	private suspend fun refresh(lithe: VirtualFile) {
		val client = litheClient(project) ?: return
		val answer = client.sendRequest { (it as LitheServer).componentStubs(DocumentParams(client.getDocumentIdentifier(lithe))) } ?: return
		val found = answer.mapNotNull { stub -> VirtualFileManager.getInstance().findFileByNioPath(Path.of(URI(stub.uri)))?.let { it to stub } }.toMap()
		val next = stubs.filterKeys { it.isValid && it !in found } + found
		if (ready && next.mapValues { it.value.code } == stubs.mapValues { it.value.code }) return
		stubs = next
		ready = true
		writeAction { project.analysisMessageBus.syncPublisher(KotlinModificationEvent.TOPIC).onModification(KotlinGlobalSourceOutOfBlockModificationEvent) }
		DaemonCodeAnalyzer.getInstance(project).restart("Lithe component headers changed")
	}
}

/** Declares the components of [ComponentStubs] whose file is in a module to the Kotlin plugin, each in its package. Registered in `lithe-kotlin.xml`. */
internal class ComponentDeclarations : KaResolveExtensionProvider() {
	/** The base scope of the module, since its content scope holds the files of its extensions, which would ask this again. */
	override fun provideExtensionsFor(module: KaModule): List<KaResolveExtension> {
		if (module !is KaSourceModule) return emptyList()
		val scope = module.baseContentScope
		val files = module.project.service<ComponentStubs>().stubs.filterKeys(scope::contains).map { (file, stub) -> StubFile(file, stub) }
		return if (files.isEmpty()) emptyList() else listOf(Declarations(files))
	}
}

private class Declarations(private val files: List<StubFile>) : KaResolveExtension() {
	override fun getKtFiles(): List<KaResolveExtensionFile> = files

	override fun getContainedPackages(): Set<FqName> = files.mapTo(HashSet()) { it.getFilePackageName() }
}

/**
 * The header of a component, named as the Kotlin of a component is (`Card.lithe.kt`), so hover and go to declaration in a `.lithe` file leave it to the server,
 * see [kotlinTarget]. Go to declaration from other Kotlin opens the `.lithe` file.
 */
private class StubFile(private val lithe: VirtualFile, private val stub: ComponentStub) : KaResolveExtensionFile() {
	override fun getFileName() = "${stub.name}.lithe.kt"

	override fun getFilePackageName() = FqName(stub.packageName)

	override fun getTopLevelClassifierNames(): Set<Name> = emptySet()

	override fun getTopLevelCallableNames(): Set<Name> = setOf(Name.identifier(stub.name))

	override fun buildFileText() = stub.code

	override fun createNavigationTargetsProvider() = object : KaResolveExtensionNavigationTargetsProvider() {
		override fun KaSession.getNavigationTargets(element: KtElement): Collection<PsiElement> = listOfNotNull(PsiManager.getInstance(element.project).findFile(lithe))
	}
}
