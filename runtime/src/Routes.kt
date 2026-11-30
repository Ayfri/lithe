package io.github.ayfri.lithe

/**
 * The values of the `:name` segments of [pattern] in [path], or null when [path] isn't one of the URLs of [pattern]: `matchRoute("/blog/:slug", "/blog/a")`
 * is `{slug=a}`. A `*` as the last segment takes the rest of the path as `*`. Empty segments and trailing slashes count for nothing, and a captured value is
 * decoded, so `%20` is a space.
 */
fun matchRoute(pattern: String, path: String): Map<String, String>? {
	val wanted = pattern.split('/').filter { it.isNotEmpty() }
	val given = path.split('/').filter { it.isNotEmpty() }
	val values = LinkedHashMap<String, String>()
	for ((index, segment) in wanted.withIndex()) {
		if (segment == "*" && index == wanted.lastIndex) {
			values["*"] = given.drop(index).joinToString("/") { percentDecode(it) }
			return values
		}
		val actual = given.getOrNull(index) ?: return null
		if (segment.startsWith(':')) values[segment.substring(1)] = percentDecode(actual) else if (segment != actual) return null
	}
	return values.takeIf { given.size == wanted.size }
}

/** [text] with its runs of `%xx` read as UTF-8 bytes, a `%` that doesn't start one stays. */
private fun percentDecode(text: String): String {
	if ('%' !in text) return text
	val decoded = StringBuilder()
	var index = 0
	while (index < text.length) {
		if (hexByte(text, index) == null) {
			decoded.append(text[index++])
			continue
		}
		val bytes = ArrayList<Byte>()
		while (true) bytes.add(hexByte(text, index)?.also { index += 3 } ?: break)
		decoded.append(bytes.toByteArray().decodeToString())
	}
	return decoded.toString()
}

private fun hexByte(text: String, index: Int): Byte? {
	if (index + 2 >= text.length || text[index] != '%') return null
	val pair = text.substring(index + 1, index + 3)
	/** `toIntOrNull` takes a sign, which `%+1` has no business being. */
	return if (pair.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) pair.toInt(16).toByte() else null
}
