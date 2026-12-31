package model

import kotlinx.serialization.Serializable

@Serializable
enum class Level { Low, High }

/** Every kind of value an island prop can hold: text, numbers, an enum, a `Long`, defaults that the server leaves out, and a list. */
@Serializable
data class Review(val author: String, val stars: Int, val level: Level = Level.Low, val id: Long = 0, val tags: List<String> = emptyList())

val reviews = listOf(Review("Ana", 5, Level.High, 9_007_199_254_740_993, listOf("fast", "kind")), Review("Bo --> <b>", 4))
