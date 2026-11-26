package io.github.ayfri.lithe

actual fun textOf(value: Any?): String = value?.toString() ?: ""
