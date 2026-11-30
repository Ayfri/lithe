package model

import kotlinx.serialization.Serializable

@Serializable
data class Review(val author: String, val stars: Int)

val reviews = listOf(Review("Ana", 5), Review("Bo --> <b>", 4))
