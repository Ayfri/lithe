package io.github.ayfri.lithe

internal actual fun append(items: Array<Any?>, index: Int, item: Any?): Array<Any?> = items.also { it.asDynamic().push(item) }
