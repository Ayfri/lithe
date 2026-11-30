package website.pages

import web.dom.document
import web.history.history
import web.location.location
import web.messaging.MessageEvent

/** A message of the preview frame: `console` with the [level] and the [text] of a console call or an uncaught error, `html` with the [text] of `#app`. */
external interface FrameMessage {
	val lithe: String?
	val level: String?
	val text: String
}

/** The message of the preview frame [event] carries. */
@OptIn(ExperimentalWasmJsInterop::class)
fun frameMessage(event: MessageEvent<*>) = event.data.unsafeCast<FrameMessage>()

/**
 * `document.execCommand`, which Kotlin's browser types leave out since it is deprecated, and which is still the only way to edit a text area while keeping
 * its undo history.
 */
private external interface EditingDocument {
	fun execCommand(command: String, showUi: Boolean, value: String): Boolean
}

/** Types [text] at the caret of the focused text area, as a keystroke would, so the undo history keeps it: `setRangeText` would clear it. */
@OptIn(ExperimentalWasmJsInterop::class)
fun insertText(text: String) {
	document.unsafeCast<EditingDocument>().execCommand("insertText", false, text)
}

/** Drops the fragment of the URL without a new history entry. */
@OptIn(ExperimentalWasmJsInterop::class)
fun removeHash() {
	history.replaceState(null, "", location.pathname + location.search)
}

/** A line of the console panel. */
class ConsoleLine(val level: String, val text: String)

/**
 * Relays what the preview writes to the console, its uncaught errors and the HTML of `#app` to the playground, the only way out of a sandboxed frame. The
 * HTML is sent at most every 100 ms, after the changes of a click settled.
 */
private val BRIDGE = """
	const send = (lithe, text, level) => parent.postMessage({ lithe, text, level }, "*");
	const format = value => {
		if (typeof value === "string") return value;
		if (value instanceof Error) return value.stack ?? String(value);
		try { return JSON.stringify(value) ?? String(value) } catch { return String(value) }
	};
	for (const level of ["log", "info", "warn", "error", "debug"]) {
		const original = console[level];
		console[level] = (...values) => {
			send("console", values.map(format).join(" "), level);
			original.apply(console, values);
		};
	}
	addEventListener("error", event => send("console", format(event.error ?? event.message), "error"));
	addEventListener("unhandledrejection", event => send("console", "Unhandled rejection: " + format(event.reason), "error"));
	addEventListener("DOMContentLoaded", () => {
		const app = document.getElementById("app");
		let queued = false;
		const snapshot = () => {
			if (queued) return;
			queued = true;
			setTimeout(() => { queued = false; send("html", app.innerHTML) }, 100);
		};
		new MutationObserver(snapshot).observe(app, { subtree: true, childList: true, attributes: true, characterData: true });
		snapshot();
	});
""".trimIndent()

/**
 * The base of the page of the preview, which a component styles further with its own `<style>`: the colors of this site as custom properties, which its
 * demos use, in the light theme the white frame shows.
 */
private val BASE = """
	:root{--paper:#f7f7f6;--paper-raised:#fff;--paper-sunk:#eeefee;--ink:#121415;--ink-muted:#5a5f63;--rule:#e1e3e3;--rule-strong:#c3c7c9;
	--accent:#08776f;--accent-soft:#08776f14;--on-accent:#fff;--grad:linear-gradient(120deg,#12c2a4,#2ba6de);--on-grad:#03191a;--good:#2f7a3a;
	--bad:#b3261e;--radius:6px;--mono:ui-monospace,Consolas,monospace}
	body{margin:0;padding:1rem;font:16px/1.5 system-ui,sans-serif;color:var(--ink);background:#fff}
""".trimIndent().replace("\n", "")

/**
 * The page of the preview frame: [script] renders the component into the empty `#app`, styled by [css]. A `</script` in the script would end the element
 * that holds it, and `<\/script` reads the same in a string, a template or a regular expression of JavaScript.
 */
fun previewDocument(script: String, css: String?): String = """
	<!doctype html>
	<html lang="en">
	<head>
	<meta charset="utf-8">
	<style>$BASE${css.orEmpty().replace("</style", "<\\/style")}</style>
	<script>$BRIDGE</script>
	</head>
	<body>
	<div id="app"></div>
	<script type="module">${script.replace("</script", "<\\/script")}</script>
	</body>
	</html>
""".trimIndent()

/** Tags of HTML that never have content, so no closing tag follows them. */
private val VOID = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr")

private val TOKEN = Regex("<!--[\\s\\S]*?-->|<[^>]+>|[^<]+")

/** [html] with one tag or text per line, indented by depth, for reading. Whitespace between tags is dropped, text is kept as it is. */
fun formatHtml(html: String): String = buildString {
	var depth = 0
	for (match in TOKEN.findAll(html)) {
		val token = match.value
		if (token.isBlank()) continue
		val closing = token.startsWith("</")
		if (closing) depth = (depth - 1).coerceAtLeast(0)
		repeat(depth) { append('\t') }
		appendLine(token.trim())
		val name = token.removePrefix("<").takeWhile { it.isLetterOrDigit() || it == '-' }.lowercase()
		if (token.startsWith("<") && !closing && !token.startsWith("<!") && !token.endsWith("/>") && name !in VOID) depth++
	}
}.trimEnd()
