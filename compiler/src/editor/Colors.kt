package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.CssItem
import io.github.ayfri.lithe.compiler.CssParser
import io.github.ayfri.lithe.compiler.Diagnostics
import io.github.ayfri.lithe.compiler.ElementNode
import io.github.ayfri.lithe.compiler.KotlinScanner
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.Node
import io.github.ayfri.lithe.compiler.Span
import io.github.ayfri.lithe.compiler.StaticAttr
import io.github.ayfri.lithe.compiler.withChildren
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.withSign

/** An sRGB color, each channel from 0 to 1. */
data class Rgba(val red: Double, val green: Double, val blue: Double, val alpha: Double = 1.0)

/** A color written at [span] of a file. */
class ColorValue(val span: Span, val color: Rgba)

/**
 * The colors of the declarations of the style blocks and of the static `style` attributes: hex, `rgb()`, `hsl()`, `hwb()`, `oklab()`, `oklch()` and the
 * named ones. A color computed from a variable, from another color or by a Kotlin value has none.
 */
fun colors(source: LitheSource): List<ColorValue> {
	val content = source.content
	val file = parsed(source)
	val found = ArrayList<ColorValue>()
	val diagnostics = Diagnostics(source)
	val scanner = KotlinScanner(content, diagnostics)

	fun items(items: List<CssItem>) {
		for (item in items) {
			if (item is CssItem.Rule) items(item.items)
			else if (content[item.span.start] != '@') {
				val colon = content.indexOf(':', item.span.start)
				if (colon in 0..<item.span.end) scan(content, scanner, Span(colon + 1, item.span.end), found)
			}
		}
	}
	for (block in file.styles) items(CssParser(content, scanner, diagnostics, block.content).parse())

	fun attributes(nodes: List<Node>) {
		for (node in nodes) {
			if (node is ElementNode) {
				val style = node.attributes.firstOrNull { it.name == "style" } as? StaticAttr
				if (style?.value != null) {
					val equals = content.indexOf('=', style.span.start)
					if (equals in 0..<style.span.end) {
						/** Only what follows the `:` of a declaration is a value. */
						for (match in INLINE_VALUE.findAll(content, equals + 1).takeWhile { it.range.first < style.span.end }) {
							val range = match.groups[1]!!.range
							scan(content, scanner, Span(range.first, range.last + 1), found)
						}
					}
				}
			}
			node.withChildren { it.also(::attributes) }
		}
	}
	attributes(file.markup)
	return found.sortedBy { it.span.start }
}

private val INLINE_VALUE = Regex(":([^;\"']*)")
private val HEX = Regex("#(?:[0-9a-fA-F]{8}|[0-9a-fA-F]{6}|[0-9a-fA-F]{3,4})(?![\\w-])")
private val FUNCTION = Regex("(rgba?|hsla?|hwb|oklab|oklch)\\(([^()$]*)\\)", RegexOption.IGNORE_CASE)
private val WORD = Regex("[\\w-]+")
private val ARGUMENTS = Regex("[\\s,/]+")

/** The colors of the value written in [span]. */
private fun scan(text: String, scanner: KotlinScanner, span: Span, found: MutableList<ColorValue>) {
	var at = span.start
	while (at < span.end) {
		val char = text[at]
		when {
			text.startsWith("/*", at) -> at = text.indexOf("*/", at + 2).let { if (it < 0) span.end else it + 2 }
			char == '"' || char == '\'' -> at = text.indexOf(char, at + 1).let { if (it < 0) span.end else it + 1 }
			text.startsWith("\${", at) -> at = scanner.closing(at + 1).let { if (it < 0) span.end else it + 1 }
			text.startsWith("url(", at, ignoreCase = true) -> at = text.indexOf(')', at).let { if (it < 0) span.end else it + 1 }
			char == '#' -> {
				val match = HEX.matchAt(text, at)
				if (match != null) found += ColorValue(Span(at, at + match.value.length), hex(match.value.drop(1)))
				at += match?.value?.length ?: 1
			}
			char.isLetterOrDigit() || char == '-' || char == '_' || char == '$' -> {
				val function = FUNCTION.matchAt(text, at)
				val written = function?.let { function(it.groupValues[1].lowercase(), it.groupValues[2].trim()) }
				if (function != null && written != null) {
					found += ColorValue(Span(at, at + function.value.length), written)
					at += function.value.length
				} else {
					val word = WORD.matchAt(text, at + if (char == '$') 1 else 0)
					val name = word?.value?.lowercase()
					/** `red(` is a function and `$red` a Kotlin value. */
					if (word != null && char != '$' && text.getOrNull(word.range.last + 1) != '(') {
						val color = if (name == "transparent") Rgba(0.0, 0.0, 0.0, 0.0) else NAMED_COLORS[name]
						if (color != null) found += ColorValue(Span(at, word.range.last + 1), color)
					}
					at = word?.let { it.range.last + 1 } ?: (at + 1)
				}
			}
			else -> at++
		}
	}
}

private fun hex(digits: String): Rgba {
	val full = if (digits.length < 6) digits.map { "$it$it" }.joinToString("") else digits
	fun channel(index: Int) = full.substring(index * 2, index * 2 + 2).toInt(16) / 255.0
	return Rgba(channel(0), channel(1), channel(2), if (full.length == 8) channel(3) else 1.0)
}

/** A number of a color function, [whole] being what `100%` stands for. `none` is 0. */
private fun number(written: String, whole: Double): Double? = when {
	written.equals("none", ignoreCase = true) -> 0.0
	written.endsWith('%') -> written.dropLast(1).toDoubleOrNull()?.let { it / 100 * whole }
	else -> written.toDoubleOrNull()
}

/** An angle in degrees. */
private fun angle(written: String): Double? {
	val units = listOf("deg" to 1.0, "grad" to 0.9, "turn" to 360.0, "rad" to 180 / PI)
	val (unit, degrees) = units.firstOrNull { written.endsWith(it.first, ignoreCase = true) } ?: ("" to 1.0)
	return number(written.dropLast(unit.length), 360.0)?.times(degrees)
}

private fun function(name: String, arguments: String): Rgba? {
	val parts = arguments.split(ARGUMENTS).filter { it.isNotEmpty() }
	if (parts.size !in 3..4) return null
	val alpha = if (parts.size == 4) number(parts[3], 1.0) ?: return null else 1.0
	fun values(first: Double, second: Double, third: Double) = listOf(first, second, third).mapIndexed { index, whole -> number(parts[index], whole) }
	val color = when (name) {
		"rgb", "rgba" -> {
			val (r, g, b) = values(255.0, 255.0, 255.0)
			Rgba((r ?: return null) / 255, (g ?: return null) / 255, (b ?: return null) / 255)
		}
		"hsl", "hsla" -> hsl(angle(parts[0]) ?: return null, (number(parts[1], 100.0) ?: return null) / 100, (number(parts[2], 100.0) ?: return null) / 100)
		"hwb" -> {
			val hue = angle(parts[0]) ?: return null
			val white = (number(parts[1], 100.0) ?: return null) / 100
			val black = (number(parts[2], 100.0) ?: return null) / 100
			if (white + black >= 1) (white / (white + black)).let { Rgba(it, it, it) }
			else hsl(hue, 1.0, 0.5).let { pure ->
				fun mix(channel: Double) = channel * (1 - white - black) + white
				Rgba(mix(pure.red), mix(pure.green), mix(pure.blue))
			}
		}
		"oklab" -> {
			val (l, a, b) = values(1.0, 0.4, 0.4)
			fromOklab(l ?: return null, a ?: return null, b ?: return null)
		}
		else -> {
			val lightness = number(parts[0], 1.0) ?: return null
			val chroma = number(parts[1], 0.4) ?: return null
			val hue = (angle(parts[2]) ?: return null) * PI / 180
			fromOklab(lightness, chroma * cos(hue), chroma * sin(hue))
		}
	}
	return Rgba(color.red.coerceIn(0.0, 1.0), color.green.coerceIn(0.0, 1.0), color.blue.coerceIn(0.0, 1.0), alpha.coerceIn(0.0, 1.0))
}

private fun hsl(hue: Double, saturation: Double, lightness: Double): Rgba {
	fun channel(n: Int): Double {
		val k = (n + (hue.mod(360.0)) / 30).mod(12.0)
		return lightness - saturation * min(lightness, 1 - lightness) * max(-1.0, minOf(k - 3, 9 - k, 1.0))
	}
	return Rgba(channel(0), channel(8), channel(4))
}

/** The matrices of https://www.w3.org/TR/css-color-4/#color-conversion-code. */
private fun fromOklab(lightness: Double, a: Double, b: Double): Rgba {
	val long = (lightness + 0.3963377774 * a + 0.2158037573 * b).pow(3)
	val medium = (lightness - 0.1055613458 * a - 0.0638541728 * b).pow(3)
	val short = (lightness - 0.0894841775 * a - 1.2914855480 * b).pow(3)
	fun gamma(linear: Double) = if (abs(linear) <= 0.0031308) linear * 12.92 else (1.055 * abs(linear).pow(1 / 2.4) - 0.055).withSign(linear)
	return Rgba(
		gamma(4.0767416621 * long - 3.3077115913 * medium + 0.2309699292 * short),
		gamma(-1.2684380046 * long + 2.6097574011 * medium - 0.3413193965 * short),
		gamma(-0.0041960863 * long - 0.7034186147 * medium + 1.7076147010 * short),
	)
}

/** Lightness, a and b. */
private fun oklab(color: Rgba): Triple<Double, Double, Double> {
	fun linear(channel: Double) = if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)
	val r = linear(color.red)
	val g = linear(color.green)
	val b = linear(color.blue)
	val long = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
	val medium = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
	val short = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
	return Triple(
		0.2104542553 * long + 0.7936177850 * medium - 0.0040720468 * short,
		1.9779984951 * long - 2.4285922050 * medium + 0.4505937099 * short,
		0.0259040371 * long + 0.7827717662 * medium - 0.8086757660 * short,
	)
}

/** Hue in degrees, saturation and lightness. */
private fun hslOf(color: Rgba): Triple<Double, Double, Double> {
	val high = maxOf(color.red, color.green, color.blue)
	val low = minOf(color.red, color.green, color.blue)
	val range = high - low
	val lightness = (high + low) / 2
	if (range == 0.0) return Triple(0.0, 0.0, lightness)
	val sector = when (high) {
		color.red -> ((color.green - color.blue) / range).mod(6.0)
		color.green -> (color.blue - color.red) / range + 2
		else -> (color.red - color.green) / range + 4
	}
	return Triple(sector * 60, range / (1 - abs(2 * lightness - 1)), lightness)
}

/** A number with at most [decimals] of them. */
private fun rounded(value: Double, decimals: Int): String {
	val factor = 10.0.pow(decimals)
	val result = (value * factor).roundToInt() / factor
	return if (result == result.toLong().toDouble()) result.toLong().toString() else result.toString()
}

private fun write(format: String, color: Rgba, commas: Boolean): String {
	val percent = "${rounded(color.alpha * 100, 1)}%"
	fun function(name: String, values: List<String>) = when {
		commas -> {
			val translucent = color.alpha < 1
			val all = if (translucent) values + rounded(color.alpha, 3) else values
			"$name${if (translucent) "a" else ""}(${all.joinToString()})"
		}
		else -> "$name(${values.joinToString(" ")}${if (color.alpha < 1) " / $percent" else ""})"
	}
	fun byte(channel: Double) = (channel * 255).roundToInt()
	return when (format) {
		"rgb" -> function("rgb", listOf(color.red, color.green, color.blue).map { byte(it).toString() })
		"hsl" -> hslOf(color).let { (h, s, l) -> function("hsl", listOf(rounded(h, 0), "${rounded(s * 100, 1)}%", "${rounded(l * 100, 1)}%")) }
		"hwb" -> {
			val white = minOf(color.red, color.green, color.blue)
			val black = 1 - maxOf(color.red, color.green, color.blue)
			function("hwb", listOf(rounded(hslOf(color).first, 0), "${rounded(white * 100, 1)}%", "${rounded(black * 100, 1)}%"))
		}
		"oklab" -> oklab(color).let { (l, a, b) -> function("oklab", listOf("${rounded(l * 100, 1)}%", rounded(a, 3), rounded(b, 3))) }
		"oklch" -> oklab(color).let { (l, a, b) ->
			val chroma = hypot(a, b)
			/** The hue of a gray means nothing. */
			val hue = if (chroma < 0.0005) 0.0 else (atan2(b, a) * 180 / PI).mod(360.0)
			function("oklch", listOf("${rounded(l * 100, 1)}%", rounded(chroma, 3), rounded(hue, 1)))
		}
		else -> {
			val channels = listOf(color.red, color.green, color.blue) + if (color.alpha < 1) listOf(color.alpha) else emptyList()
			channels.joinToString("", "#") { byte(it).toString(16).padStart(2, '0') }
		}
	}
}

/** The ways to write [color] over [written], in the format of [written] first. */
fun colorTexts(written: String, color: Rgba): List<String> {
	val name = written.substringBefore('(').lowercase()
	val current = when {
		written.startsWith('#') -> "hex"
		name == "rgba" -> "rgb"
		name == "hsla" -> "hsl"
		name in setOf("rgb", "hsl", "hwb", "oklab", "oklch") -> name
		/** A picked color rarely has a name. */
		else -> "hex"
	}
	val commas = ',' in written
	return (listOf(current) + listOf("hex", "rgb", "hsl", "oklch")).distinct().map { format ->
		val text = write(format, color, commas && format == current)
		/** `#FF0000` stays in upper case. */
		if (format == "hex" && written.startsWith('#') && written.any { it in 'A'..'F' } && written.none { it in 'a'..'f' }) text.uppercase() else text
	}
}

/** The named colors of CSS. */
private val NAMED_COLORS: Map<String, Rgba> = """
aliceblue:f0f8ff antiquewhite:faebd7 aqua:00ffff aquamarine:7fffd4 azure:f0ffff beige:f5f5dc bisque:ffe4c4 black:000000
blanchedalmond:ffebcd blue:0000ff blueviolet:8a2be2 brown:a52a2a burlywood:deb887 cadetblue:5f9ea0 chartreuse:7fff00
chocolate:d2691e coral:ff7f50 cornflowerblue:6495ed cornsilk:fff8dc crimson:dc143c cyan:00ffff darkblue:00008b darkcyan:008b8b
darkgoldenrod:b8860b darkgray:a9a9a9 darkgreen:006400 darkgrey:a9a9a9 darkkhaki:bdb76b darkmagenta:8b008b darkolivegreen:556b2f
darkorange:ff8c00 darkorchid:9932cc darkred:8b0000 darksalmon:e9967a darkseagreen:8fbc8f darkslateblue:483d8b darkslategray:2f4f4f
darkslategrey:2f4f4f darkturquoise:00ced1 darkviolet:9400d3 deeppink:ff1493 deepskyblue:00bfff dimgray:696969 dimgrey:696969
dodgerblue:1e90ff firebrick:b22222 floralwhite:fffaf0 forestgreen:228b22 fuchsia:ff00ff gainsboro:dcdcdc ghostwhite:f8f8ff
gold:ffd700 goldenrod:daa520 gray:808080 green:008000 greenyellow:adff2f grey:808080 honeydew:f0fff0 hotpink:ff69b4
indianred:cd5c5c indigo:4b0082 ivory:fffff0 khaki:f0e68c lavender:e6e6fa lavenderblush:fff0f5 lawngreen:7cfc00 lemonchiffon:fffacd
lightblue:add8e6 lightcoral:f08080 lightcyan:e0ffff lightgoldenrodyellow:fafad2 lightgray:d3d3d3 lightgreen:90ee90
lightgrey:d3d3d3 lightpink:ffb6c1 lightsalmon:ffa07a lightseagreen:20b2aa lightskyblue:87cefa lightslategray:778899
lightslategrey:778899 lightsteelblue:b0c4de lightyellow:ffffe0 lime:00ff00 limegreen:32cd32 linen:faf0e6 magenta:ff00ff
maroon:800000 mediumaquamarine:66cdaa mediumblue:0000cd mediumorchid:ba55d3 mediumpurple:9370db mediumseagreen:3cb371
mediumslateblue:7b68ee mediumspringgreen:00fa9a mediumturquoise:48d1cc mediumvioletred:c71585 midnightblue:191970 mintcream:f5fffa
mistyrose:ffe4e1 moccasin:ffe4b5 navajowhite:ffdead navy:000080 oldlace:fdf5e6 olive:808000 olivedrab:6b8e23 orange:ffa500
orangered:ff4500 orchid:da70d6 palegoldenrod:eee8aa palegreen:98fb98 paleturquoise:afeeee palevioletred:db7093 papayawhip:ffefd5
peachpuff:ffdab9 peru:cd853f pink:ffc0cb plum:dda0dd powderblue:b0e0e6 purple:800080 rebeccapurple:663399 red:ff0000
rosybrown:bc8f8f royalblue:4169e1 saddlebrown:8b4513 salmon:fa8072 sandybrown:f4a460 seagreen:2e8b57 seashell:fff5ee sienna:a0522d
silver:c0c0c0 skyblue:87ceeb slateblue:6a5acd slategray:708090 slategrey:708090 snow:fffafa springgreen:00ff7f steelblue:4682b4
tan:d2b48c teal:008080 thistle:d8bfd8 tomato:ff6347 turquoise:40e0d0 violet:ee82ee wheat:f5deb3 white:ffffff whitesmoke:f5f5f5
yellow:ffff00 yellowgreen:9acd32
""".trim().split(Regex("\\s+")).associate { it.substringBefore(':') to hex(it.substringAfter(':')) }
