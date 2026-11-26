package io.github.ayfri.lithe

infix fun String.on(condition: Boolean): String = if (condition) this else ""
