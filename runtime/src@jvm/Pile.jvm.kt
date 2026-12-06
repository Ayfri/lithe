package io.github.ayfri.lithe

internal actual fun append(items: Array<Any?>, index: Int, item: Any?): Array<Any?> =
	(if (index < items.size) items else items.copyOf(maxOf(8, index * 2))).also { it[index] = item }
