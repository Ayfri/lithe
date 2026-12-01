package io.github.ayfri.lithe.intellij

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.URI
import java.net.URLDecoder

class ErrorReportTest {
	private fun parameters(url: String) = URI(url).rawQuery.split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }

	@Test
	fun theIssueIsTitledWithTheErrorAndCarriesWhatItNeeds() {
		val trace = "java.lang.IllegalStateException: no server\n\tat io.github.ayfri.lithe.intellij.A.run(A.kt:1)\n\tat B.run(B.kt:2)"
		val url = issueUrl(trace, "0.1.0", "IntelliJ IDEA 2026.3 (IU-263), Windows 11, 25", "It broke when I opened a file.")
		assertTrue(url.startsWith("https://github.com/Ayfri/lithe/issues/new?"), url)
		val fields = parameters(url)
		assertEquals("[IntelliJ] java.lang.IllegalStateException: no server", fields["title"])
		assertEquals("intellij", fields["labels"])
		val body = fields.getValue("body")
		for (expected in listOf("It broke when I opened a file.", "- Lithe plugin: 0.1.0", "IntelliJ IDEA 2026.3", "at B.run(B.kt:2)")) assertTrue(expected in body, expected)
	}

	@Test
	fun aLongTraceIsCutToKeepTheAddressUsable() {
		val trace = "java.lang.Error: x\n" + (1..2000).joinToString("\n") { "\tat io.github.ayfri.lithe.intellij.Frame$it.run(Frame.kt:$it)" }
		val url = issueUrl(trace, "0.1.0", "IDE", "")
		assertTrue(url.length <= MAX_ISSUE_URL_LENGTH, "${url.length}")
		val body = parameters(url).getValue("body")
		assertTrue("Frame1.run" in body && "Frame2000.run" !in body)
		/** What follows the trace is still there, so the code block is closed. */
		assertTrue(body.endsWith("\n```\n"))
	}
}
