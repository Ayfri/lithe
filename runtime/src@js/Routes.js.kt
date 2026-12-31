package io.github.ayfri.lithe

/** JavaScript's own string functions: Kotlin's split, lists and UTF-8 decoder would ship in a client that uses none of them. */
internal actual fun segments(path: String): Array<String> = path.asDynamic().split("/").filter(js("Boolean")).unsafeCast<Array<String>>()

internal actual fun restOf(segments: Array<String>, from: Int): String =
	segments.asDynamic().slice(from).map { segment: String -> percentDecode(segment) }.join("/").unsafeCast<String>()

/** Not `decodeURIComponent`, which throws on bytes that aren't UTF-8 where a `TextDecoder` puts U+FFFD. */
internal actual fun percentDecode(text: String): String = js(
	"text.replace(/(%[0-9a-fA-F]{2})+/g, function (run) { return new TextDecoder('utf-8', { ignoreBOM: true }).decode(Uint8Array.from(run.slice(1).split('%'), function (hex) { return parseInt(hex, 16) })) })",
).unsafeCast<String>()
