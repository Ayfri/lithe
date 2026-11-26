package model

data class Todo(val id: Int, val title: String, val done: Boolean = false)

val initialTodos = listOf(Todo(1, "Write the compiler", done = true), Todo(2, "Test it end to end"))

fun List<Todo>.toggle(id: Int) = map { if (it.id == id) it.copy(done = !it.done) else it }
