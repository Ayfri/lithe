package io.github.ayfri.lithe.intellij

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler
import com.intellij.openapi.project.ProjectManager
import com.intellij.testFramework.junit5.TestApplication
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TextDocumentPositionParams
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
	/**
	 * The server side of the request, which answers as the server of Lithe does for a position in a script (line 3) and for one in markup. lsp4j also asks the
	 * object for the services of the protocol when it wraps it, which this one has none of.
	 */
	private val server = Proxy.newProxyInstance(LitheServer::class.java.classLoader, arrayOf(LitheServer::class.java)) { _, method, args ->
		if (method.name != "kotlinPosition") return@newProxyInstance null
		val line = (args[0] as TextDocumentPositionParams).position.line
		CompletableFuture.completedFuture(if (line == 3) KotlinPosition("file:///app/build/generated/lithe/kotlin/App.lithe.kt", Position(10, 4)) else null)
	} as LitheServer

	/** The interface the plugin declares, connected to [server] through the JSON-RPC layer the IDE uses. */
	private val client: LitheServer = run {
		val toServer = PipedOutputStream()
		val toClient = PipedOutputStream()
		val executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
		Launcher.createLauncher(server, LitheServer::class.java, PipedInputStream(toServer), toClient, executor, null).startListening()
		Launcher.createLauncher(Any(), LitheServer::class.java, PipedInputStream(toClient), toServer, executor, null).also { it.startListening() }.remoteProxy
	}

	private fun ask(line: Int) = client.kotlinPosition(TextDocumentPositionParams(TextDocumentIdentifier("file:///app/src/App.lithe"), Position(line, 2))).get(5, TimeUnit.SECONDS)

	@Test
	fun theKotlinPositionIsRequestedByTheNameOfTheServer() {
		val answer = ask(3)!!
		assertEquals("file:///app/build/generated/lithe/kotlin/App.lithe.kt", answer.uri)
		assertEquals(10, answer.position.line)
		assertEquals(4, answer.position.character)
	}

	@Test
	fun markupHasNoKotlinPosition() {
		assertNull(ask(0))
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
