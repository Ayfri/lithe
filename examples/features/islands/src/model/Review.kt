package model

import kotlinx.serialization.Serializable

@Serializable
enum class Level { Low, High }

/** Every kind of value an island prop can hold: text, numbers, an enum, a `Long`, defaults that the server leaves out, and a list. */
@Serializable
data class Review(val author: String, val stars: Int, val level: Level = Level.Low, val id: Long = 0, val tags: List<String> = emptyList())

/** Maps of every key type, which JSON holds as text, with `Long`s among their values. No `Double` or `Float` is whole, which the browser prints short. */
@Serializable
data class Keys(
	val ints: Map<Int, Long?> = emptyMap(),
	val longs: Map<Long, List<Long>> = emptyMap(),
	val shorts: Map<Short, Byte> = emptyMap(),
	val bytes: Map<Byte, Short> = emptyMap(),
	val booleans: Map<Boolean, Float> = emptyMap(),
	val doubles: Map<Double, Double> = emptyMap(),
	val floats: Map<Float, Boolean> = emptyMap(),
	val chars: Map<Char, Char> = emptyMap(),
	val levels: Map<Level, Int> = emptyMap(),
	val unsigned: Map<UInt, ULong> = emptyMap(),
)

val keys = Keys(
	ints = mapOf(1 to 9_007_199_254_740_993, 2 to null),
	longs = mapOf(9_007_199_254_740_993 to listOf(-9_007_199_254_740_993, 1)),
	shorts = mapOf(3.toShort() to 4.toByte()),
	bytes = mapOf(5.toByte() to 6.toShort()),
	booleans = mapOf(true to 0.5f, false to 1.5f),
	doubles = mapOf(2.5 to 3.5),
	floats = mapOf(4.5f to true),
	chars = mapOf('a' to 'b'),
	levels = mapOf(Level.High to 7),
	unsigned = mapOf(4_000_000_000u to ULong.MAX_VALUE),
)

val reviews = listOf(Review("Ana", 5, Level.High, 9_007_199_254_740_993, listOf("fast", "kind")), Review("Bo --> <b>", 4))
