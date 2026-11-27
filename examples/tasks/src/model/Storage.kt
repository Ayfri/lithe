package model

/** The first line of a saved board, another one is another format. */
private const val HEADER = "tasks 1"

/** A date input takes years of more than four digits. */
private val DATE = Regex("\\d{4,6}-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])")

/** One line for the last id, then one per list and per task, with fields separated by tabs. Written by hand to ship no serialization library. */
fun Board.encode(): String {
	val records = listOf(listOf("last", "$lastId")) + lists.map { listOf("list", "${it.id}", escape(it.name)) } +
		tasks.map { listOf("task", "${it.id}", "${it.list}", "${it.done}", it.priority.name, it.due, escape(it.title), escape(it.notes)) }
	return (listOf(HEADER) + records.map { it.joinToString("\t") }).joinToString("\n")
}

/** The board of [text], or null when it isn't one [encode] wrote. */
fun decodeBoard(text: String): Board? {
	val lines = text.split('\n')
	if (lines.first() != HEADER) return null
	val lists = ArrayList<TaskList>()
	val tasks = ArrayList<Task>()
	var lastId: Int? = null
	for (line in lines.drop(1)) {
		val fields = line.split('\t')
		val id = fields.getOrNull(1)?.toIntOrNull() ?: return null
		when {
			fields[0] == "last" && fields.size == 2 -> lastId = id
			fields[0] == "list" && fields.size == 3 -> lists += TaskList(id, unescape(fields[2]))
			fields[0] == "task" && fields.size == 8 -> tasks += Task(
				id = id,
				list = fields[2].toIntOrNull() ?: return null,
				done = fields[3].toBooleanStrictOrNull() ?: return null,
				priority = Priority.entries.firstOrNull { it.name == fields[4] } ?: return null,
				due = fields[5].takeIf { it.isEmpty() || DATE.matches(it) } ?: return null,
				title = unescape(fields[6]),
				notes = unescape(fields[7]),
			)
			else -> return null
		}
	}
	return Board(lists, tasks, lastId ?: return null).takeIf { board -> board.lists.any { it.id == INBOX } }
}

private fun escape(text: String) = text.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

private val ESCAPE = Regex("\\\\(.)")

private fun unescape(text: String) = ESCAPE.replace(text) {
	when (val char = it.groupValues[1]) {
		"t" -> "\t"
		"n" -> "\n"
		"r" -> "\r"
		else -> char
	}
}
