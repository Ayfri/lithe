package io.github.ayfri.lithe

import java.math.BigDecimal

actual fun textOf(value: Any?): String = when (value) {
	null -> ""
	is Double -> jsNumber(value, value.toString())
	/** A JavaScript number is a double holding the float's decimal digits, so `0.1f` stays `0.1`. */
	is Float -> jsNumber(value.toDouble(), value.toString())
	else -> value.toString()
}

internal actual fun words(text: String): String = buildString {
	var word = -1
	for (index in 0..text.length) {
		if (index == text.length || text[index] == ' ' || text[index] in '\t'..'\r') {
			if (word < 0) continue
			if (isNotEmpty()) append(' ')
			appendRange(text, word, index)
			word = -1
		} else if (word < 0) word = index
	}
}

/** Trims the blanks JavaScript's `trim` does, which the browser uses: Kotlin's also take U+001C to U+001F, and leave U+FEFF. */
internal actual fun declarations(style: String): String =
	style.trim { it == '\uFEFF' || it.isWhitespace() && it !in '\u001C'..'\u001F' }.trimEnd(';')

/** JavaScript writes plain digits in this range, without the `.0` or the `E` of the JVM. */
private fun jsNumber(value: Double, digits: String): String {
	val magnitude = kotlin.math.abs(value)
	return when {
		!value.isFinite() -> value.toString()
		value == 0.0 -> "0"
		magnitude >= 1e-6 && magnitude < 1e21 -> BigDecimal(digits).stripTrailingZeros().toPlainString()
		else -> digits.lowercase().replace(".0e", "e").replace(EXPONENT, "e+$1")
	}
}

private val EXPONENT = Regex("e(\\d)")
