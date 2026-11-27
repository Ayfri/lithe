package model

enum class Priority(val label: String) { Normal("Normal"), High("High"), Urgent("Urgent") }

data class Task(
	val id: Int,
	val title: String,
	val list: Int = INBOX,
	val done: Boolean = false,
	val priority: Priority = Priority.Normal,
	/** `YYYY-MM-DD` like the value of a date input, which compares like a text, or empty without a due date. */
	val due: String = "",
	val notes: String = "",
)

data class TaskList(val id: Int, val name: String)

/** The list every board has, which takes the tasks of a deleted one. */
const val INBOX = 1

/** What the sidebar shows tasks of. */
sealed interface View {
	data object Today : View
	data object Upcoming : View
	data object Everything : View
	data class Of(val list: Int) : View

	fun holds(task: Task, today: String) = when (this) {
		Today -> task.due.isNotEmpty() && task.due <= today
		Upcoming -> task.due > today
		Everything -> true
		is Of -> task.list == list
	}
}

enum class Filter(val label: String) { Open("Open"), Done("Done"), Both("All") }

enum class Order(val label: String) { Manual("My order"), Due("Due date"), Priority("Priority") }

/**
 * Every list and task. Each change gives another board, which the state holding it compares with the previous one. [lastId] only grows, so what an undo
 * brings back never shares its id with what was added since.
 */
data class Board(val lists: List<TaskList> = listOf(TaskList(INBOX, "Inbox")), val tasks: List<Task> = emptyList(), val lastId: Int = INBOX) {
	fun name(view: View) = when (view) {
		View.Today -> "Today"
		View.Upcoming -> "Upcoming"
		View.Everything -> "Everything"
		is View.Of -> lists.firstOrNull { it.id == view.list }?.name.orEmpty()
	}

	fun open(view: View, today: String) = tasks.count { !it.done && view.holds(it, today) }

	/** The tasks of [view] that pass [filter] and contain [query], in [order]. */
	fun shown(view: View, filter: Filter, order: Order, query: String, today: String): List<Task> {
		val found = tasks.filter { task ->
			view.holds(task, today) &&
				(filter == Filter.Both || task.done == (filter == Filter.Done)) &&
				(query.isBlank() || task.title.contains(query.trim(), ignoreCase = true) || task.notes.contains(query.trim(), ignoreCase = true))
		}
		return when (order) {
			Order.Manual -> found
			/** A task without a due date comes after the dated ones. */
			Order.Due -> found.sortedBy { it.due.ifEmpty { "~" } }
			Order.Priority -> found.sortedByDescending { it.priority }
		}
	}

	/** Puts [task] first, with an id of its own. */
	fun add(task: Task) = copy(tasks = listOf(task.copy(id = lastId + 1)) + tasks, lastId = lastId + 1)

	fun update(task: Task) = copy(tasks = tasks.map { if (it.id == task.id) task else it })

	fun complete(ids: Set<Int>) = copy(tasks = tasks.map { if (it.id in ids) it.copy(done = true) else it })

	fun remove(ids: Set<Int>) = copy(tasks = tasks.filterNot { it.id in ids })

	/** The places and tasks [remove] takes out, which [restore] puts back. */
	fun places(ids: Set<Int>) = tasks.withIndex().filter { it.value.id in ids }

	fun restore(removed: List<IndexedValue<Task>>): Board {
		val restored = tasks.toMutableList()
		for ((index, task) in removed) {
			/** Another tab may have deleted the list since. */
			val list = if (lists.any { it.id == task.list }) task.list else INBOX
			restored.add(index.coerceAtMost(restored.size), task.copy(list = list))
		}
		return copy(tasks = restored)
	}

	/** Moves the task [id] to the place of [target], which shifts toward the place [id] leaves. */
	fun move(id: Int, target: Int): Board {
		val from = tasks.indexOfFirst { it.id == id }
		val to = tasks.indexOfFirst { it.id == target }
		if (from < 0 || to < 0 || from == to) return this
		val moved = tasks.toMutableList()
		moved.add(to, moved.removeAt(from))
		return copy(tasks = moved)
	}

	fun addList(name: String) = copy(lists = lists + TaskList(lastId + 1, name), lastId = lastId + 1)

	/** Removes a list and moves its tasks to the inbox. */
	fun removeList(id: Int) = copy(lists = lists.filterNot { it.id == id }, tasks = tasks.map { if (it.list == id) it.copy(list = INBOX) else it })

	/** Brings back [list] at [index] with the tasks [ids] that [removeList] moved out of it. */
	fun restoreList(index: Int, list: TaskList, ids: Set<Int>) = copy(
		lists = lists.toMutableList().apply { add(index.coerceAtMost(size), list) },
		tasks = tasks.map { if (it.id in ids) it.copy(list = list.id) else it },
	)
}

/** What a first visit shows, dated around [today]. */
fun sampleBoard(today: String): Board {
	val tomorrow = addDays(today, 1)
	return Board(
		listOf(TaskList(INBOX, "Inbox"), TaskList(2, "Work"), TaskList(3, "Home")),
		listOf(
			Task(1, "Send the invoice to the printer", list = 2, priority = Priority.Urgent, due = today),
			Task(2, "Water the plants", list = 3, due = today),
			Task(3, "Prepare the slides for Thursday", list = 2, priority = Priority.High, due = tomorrow, notes = "Keep it under ten slides."),
			Task(4, "Book the train tickets", priority = Priority.High, due = addDays(today, 5)),
			Task(5, "Read the chapter on type inference"),
			Task(6, "Renew the library card", list = 3, done = true),
		),
		lastId = 6,
	)
}
