package io.github.ayfri.lithe

actual fun textOf(value: Any?): String = value?.toString() ?: ""

/** JavaScript's own string functions: walking the characters brings Kotlin's `Char` and `StringBuilder`, and their exceptions, into the client. */
internal actual fun words(text: String): String = text.asDynamic().split(js("/[\\t-\\r ]+/")).filter(js("Boolean")).join(" ").unsafeCast<String>()

internal actual fun declarations(style: String): String = style.asDynamic().trim().replace(js("/;+$/"), "").unsafeCast<String>()
