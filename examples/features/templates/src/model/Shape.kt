package model

sealed interface Shape {
	val area: Int
}

data class Circle(val radius: Int) : Shape {
	override val area get() = 3 * radius * radius
}

data class Square(val side: Int) : Shape {
	override val area get() = side * side
}
