package io.github.ayfri.lithe.intellij

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.diagnostic.ErrorReportSubmitter
import com.intellij.openapi.diagnostic.IdeaLoggingEvent
import com.intellij.openapi.diagnostic.SubmittedReportInfo
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.Consumer
import java.awt.Component
import java.net.URLEncoder

private const val NEW_ISSUE_URL = "https://github.com/Ayfri/lithe/issues/new"

/** GitHub and browsers start rejecting an address past about 8,000 characters, so the stack trace is cut to fit. */
internal const val MAX_ISSUE_URL_LENGTH = 8000

private const val MAX_TITLE_LENGTH = 120

/** Opens a GitHub issue the error fills in, which needs no server to host: whoever reports it reads everything before it is posted. */
internal class LitheErrorReportSubmitter : ErrorReportSubmitter() {
	override fun getReportActionText() = "Open a GitHub Issue"

	override fun getPrivacyNoticeText() = "Opens an issue filled in with the error in your browser. Nothing is sent until you post it there."

	override fun submit(events: Array<out IdeaLoggingEvent>, additionalInfo: String?, parentComponent: Component, consumer: Consumer<in SubmittedReportInfo>): Boolean {
		val event = events.firstOrNull() ?: return false
		val application = ApplicationInfo.getInstance()
		val environment = "${application.fullApplicationName} (${application.build.asString()}), ${SystemInfo.OS_NAME} ${SystemInfo.OS_VERSION}, ${SystemInfo.JAVA_RUNTIME_VERSION}"
		BrowserUtil.browse(issueUrl(event.throwableText, pluginDescriptor.version, environment, additionalInfo.orEmpty()))
		consumer.consume(SubmittedReportInfo(SubmittedReportInfo.SubmissionStatus.NEW_ISSUE))
		return true
	}
}

/** The address of a new issue, titled with the first line of [trace], which keeps as many of its lines as [MAX_ISSUE_URL_LENGTH] allows. */
internal fun issueUrl(trace: String, pluginVersion: String, environment: String, description: String): String {
	val head = "## What happened\n\n$description\n\n## Environment\n\n- Lithe plugin: $pluginVersion\n- IDE: $environment\n\n## Stack trace\n\n```\n"
	val tail = "\n```\n"
	val prefix = "$NEW_ISSUE_URL?labels=intellij&title=${"[IntelliJ] ${trace.lineSequence().first().take(MAX_TITLE_LENGTH)}".encoded()}&body="
	var budget = MAX_ISSUE_URL_LENGTH - prefix.length - head.encoded().length - tail.encoded().length
	val kept = trace.lines().takeWhile { line -> (budget - line.encoded().length - "%0A".length).also { budget = it } >= 0 }
	return prefix + (head + kept.joinToString("\n") + tail).encoded()
}

private fun String.encoded() = URLEncoder.encode(this, Charsets.UTF_8)
