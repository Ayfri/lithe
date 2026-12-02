package io.github.ayfri.lithe.intellij

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.TextRange
import com.intellij.testFramework.junit5.TestApplication
import com.intellij.platform.lsp.api.customization.LspHoverDisabled
import org.eclipse.lsp4j.Hover
import org.eclipse.lsp4j.MarkupContent
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.jsonrpc.Launcher
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.lang.reflect.Proxy
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@TestApplication
class KotlinAnalysisTest {
	/** `val a = 1` of the source, at offset 10, is copied at column 4 of the second Kotlin line. */
	private val map = KotlinMap("package app\n    val a = 1\n", listOf(KotlinCopy(line = 1, column = 4, length = 9, offset = 10)))

	/**
	 * The server side of the request, which answers as the server of Lithe does for a file that compiles and for one that doesn't. lsp4j also asks the object for
	 * the services of the protocol when it wraps it, which this one has none of.
	 */
	private val server = Proxy.newProxyInstance(LitheServer::class.java.classLoader, arrayOf(LitheServer::class.java)) { _, method, args ->
		when (method.name) {
			"kotlinMap" -> CompletableFuture.completedFuture(if ((args[0] as KotlinMapParams).text.isNotEmpty()) map else null)
			"litheHover" -> CompletableFuture.completedFuture((args[0] as LitheHoverParams).let { Hover(MarkupContent("markdown", "kotlin ${it.kotlin} at ${it.position.line}")) })
			else -> null
		}
	} as LitheServer

	/** The interface the plugin declares, connected to [server] through the JSON-RPC layer the IDE uses. */
	private val client: LitheServer = run {
		val toServer = PipedOutputStream()
		val toClient = PipedOutputStream()
		val executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
		Launcher.createLauncher(server, LitheServer::class.java, PipedInputStream(toServer), toClient, executor, null).startListening()
		Launcher.createLauncher(Any(), LitheServer::class.java, PipedInputStream(toClient), toServer, executor, null).also { it.startListening() }.remoteProxy
	}

	private fun ask(text: String) = client.kotlinMap(KotlinMapParams(TextDocumentIdentifier("file:///app/src/App.lithe"), text)).get(5, TimeUnit.SECONDS)

	@Test
	fun theKotlinMapIsRequestedByTheNameOfTheServer() {
		val answer = ask("<script kotlin></script>")!!
		assertEquals(map.code, answer.code)
		assertEquals(1, answer.copies.size)
		assertEquals(4, answer.copies.single().column)
		assertEquals(10, answer.copies.single().offset)
	}

	@Test
	fun aFileThatDoesNotCompileHasNoKotlin() {
		assertNull(ask(""))
	}

	@Test
	fun aPositionMapsToTheKotlinAndBack() {
		val mapping = KotlinMapping(map.code, map.copies)
		val generated = mapping.generated(14)!!
		assertEquals("package app\n".length + 4 + 4, generated)
		assertEquals(14, mapping.source(generated))
	}

	@Test
	fun markupAndKotlinOfTheCompilerHaveNoCounterpart() {
		val mapping = KotlinMapping(map.code, map.copies)
		assertNull(mapping.generated(2))
		assertNull(mapping.source(3))
	}

	@Test
	fun aRangeMapsBackOnlyWhenBothEndsAreCopied() {
		val mapping = KotlinMapping(map.code, map.copies)
		val start = "package app\n".length + 4
		assertEquals(TextRange(10, 19), mapping.source(TextRange(start, start + 9)))
		assertNull(mapping.source(TextRange(0, start + 9)))
	}

	@Test
	fun theHoverTellsTheServerThatTheEditorResolvesKotlin() {
		val hover = client.litheHover(LitheHoverParams(TextDocumentIdentifier("file:///app/src/App.lithe"), Position(3, 2))).get(5, TimeUnit.SECONDS)
		assertEquals("kotlin true at 3", hover!!.contents.right.value)
	}

	/** The IDE of the tests has the Kotlin plugin, so the hover of the protocol gives way to the one that shares its page with the Kotlin. */
	@Test
	fun theHoverOfTheProtocolIsOffWhereTheKotlinPluginIs() {
		assertEquals(LspHoverDisabled, LitheCustomization().hoverCustomizer)
	}

	@Test
	fun theClientDescriptorSpeaksThatInterface() {
		assertEquals(LitheServer::class.java, LitheLspClientDescriptor(ProjectManager.getInstance().defaultProject).lsp4jServerClass)
	}

	@Test
	fun theGoToDeclarationIsRegistered() {
		assertTrue(GotoDeclarationHandler.EP_NAME.extensionList.any { it is KotlinGotoDeclarationHandler })
	}
}
