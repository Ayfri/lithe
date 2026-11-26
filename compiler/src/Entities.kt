package io.github.ayfri.lithe.compiler

/** Character references: decimal and hexadecimal numbers plus a small set of names. A bare `&` is not a reference. */
object Entities {
	/** A reference of [length] characters, [value] is null when its name or number is unknown. */
	class Reference(val length: Int, val value: String?)

	/** Code points by name, `nbsp` is 160, `hellip` the ellipsis, `mdash` and `ndash` the long dashes, `laquo` and `raquo` the angle quotes. */
	private val NAMED = mapOf(
		"amp" to '&'.code, "lt" to '<'.code, "gt" to '>'.code, "quot" to '"'.code, "apos" to '\''.code, "nbsp" to 0xA0, "copy" to 0xA9, "reg" to 0xAE,
		"hellip" to 0x2026, "mdash" to 0x2014, "ndash" to 0x2013, "laquo" to 0xAB, "raquo" to 0xBB,
	)
	private val REFERENCE = Regex("&(#[0-9]+|#[xX][0-9a-fA-F]+|[A-Za-z][A-Za-z0-9]*);")

	/** The reference starting at [index] of [text], or null when what follows `&` has not the shape of one. */
	fun referenceAt(text: String, index: Int): Reference? {
		val match = REFERENCE.matchAt(text, index) ?: return null
		val name = match.groupValues[1]
		val codePoint = when {
			name.startsWith("#x") || name.startsWith("#X") -> name.drop(2).toIntOrNull(16)
			name.startsWith('#') -> name.drop(1).toIntOrNull()
			else -> NAMED[name]
		}
		return Reference(match.value.length, codePoint?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) })
	}
}
