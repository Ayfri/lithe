package io.github.ayfri.lithe

internal actual fun segments(path: String): Array<String> = path.split('/').filter { it.isNotEmpty() }.toTypedArray()

internal actual fun restOf(segments: Array<String>, from: Int): String = segments.drop(from).joinToString("/") { percentDecode(it) }

internal actual fun percentDecode(text: String): String {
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
		decoded.append(decodeUtf8(bytes.toByteArray()))
	}
	return decoded.toString()
}

/** Java reads an encoded surrogate, `ED A0 80`, as one replacement character, the browser as one for each of its bytes. */
private fun decodeUtf8(bytes: ByteArray): String {
	val text = StringBuilder()
	var from = 0
	for (index in 0..<bytes.lastIndex) if (bytes[index] == 0xED.toByte() && bytes[index + 1] in 0xA0.toByte()..0xBF.toByte()) {
		text.append(bytes.decodeToString(from, index)).append('\uFFFD')
		from = index + 1
	}
	return text.append(bytes.decodeToString(from)).toString()
}

private fun hexByte(text: String, index: Int): Byte? {
	if (index + 2 >= text.length || text[index] != '%') return null
	val pair = text.substring(index + 1, index + 3)
	/** `toIntOrNull` takes a sign, which `%+1` has no business being. */
	return if (pair.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) pair.toInt(16).toByte() else null
}
