package model

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** Days since 1970-01-01 of a `YYYY-MM-DD` date, from Howard Hinnant's `days_from_civil`, which holds across months, years and leap days. */
private fun dayNumber(date: String): Int {
	val (year, month, day) = date.split('-').map { it.toInt() }
	val shifted = if (month <= 2) year - 1 else year
	val era = shifted.floorDiv(400)
	val yearOfEra = shifted - era * 400
	val dayOfYear = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
	return era * 146097 + yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear - 719468
}

/** The date [days] after [date], the reverse of [dayNumber] (`civil_from_days`). */
fun addDays(date: String, days: Int): String {
	val shifted = dayNumber(date) + days + 719468
	val era = shifted.floorDiv(146097)
	val dayOfEra = shifted - era * 146097
	val yearOfEra = (dayOfEra - dayOfEra / 1460 + dayOfEra / 36524 - dayOfEra / 146096) / 365
	val dayOfYear = dayOfEra - (365 * yearOfEra + yearOfEra / 4 - yearOfEra / 100)
	val shiftedMonth = (5 * dayOfYear + 2) / 153
	val day = dayOfYear - (153 * shiftedMonth + 2) / 5 + 1
	val month = if (shiftedMonth < 10) shiftedMonth + 3 else shiftedMonth - 9
	val year = yearOfEra + era * 400 + if (month <= 2) 1 else 0
	return isoDate(year, month, day)
}

fun isoDate(year: Int, month: Int, day: Int) = "$year-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"

/** `Today`, `Tomorrow`, `Yesterday`, `3 Dec`, or `3 Dec 2027` in another year than [today]. */
fun dueLabel(due: String, today: String) = when (dayNumber(due) - dayNumber(today)) {
	0 -> "Today"
	1 -> "Tomorrow"
	-1 -> "Yesterday"
	else -> {
		val (year, month, day) = due.split('-')
		val label = "${day.toInt()} ${MONTHS[month.toInt() - 1]}"
		if (year == today.substringBefore('-')) label else "$label $year"
	}
}
