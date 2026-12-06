package website.components

import website.model.FigureTable
import website.model.Figures

/** A bar of [Bars]: [value] sets its length against the longest one, [text] is what it reads, [ours] marks Lithe. */
class Bar(val label: String, val value: Double, val text: String, val ours: Boolean = label == "Lithe")

/** The builds someone would pick, without the reference build on a runtime made with Compose, which only the performance page shows. */
fun List<Bar>.frameworks() = filterNot { it.label.endsWith(", a reference") }

/** The number a cell of the figures starts with: `16,885` is 16885, `48.7 ms` is 48.7. */
fun number(cell: String): Double = cell.replace(",", "").takeWhile { it.isDigit() || it == '.' }.toDoubleOrNull() ?: 0.0

/** The [index]-th table under the heading [section] of the performance page. */
fun Figures.table(section: String, index: Int = 0): FigureTable? = tables.filter { it.section == section }.getOrNull(index)

fun FigureTable.cell(row: List<String>, column: String): String = row.getOrElse(columns.indexOf(column)) { "" }

/** The client of `todo` per build in the [column] of the client size table, in kilobytes. */
fun clientSize(figures: Figures, column: String): List<Bar> {
	val table = figures.table("Client size") ?: return emptyList()
	return table.rows.map { row ->
		val bytes = number(table.cell(row, column))
		Bar(row.first(), bytes, "${(bytes / 100).toInt() / 10.0} KB")
	}
}

/** The [metric] of the page load table, per build, on a CPU slowed [cpu] times (`1x` or `4x`). */
fun pageLoad(figures: Figures, metric: String, cpu: String): List<Bar> {
	val table = figures.table("Page load") ?: return emptyList()
	return table.rows.filter { table.cell(it, "CPU") == cpu }.map { row ->
		val cell = table.cell(row, metric)
		Bar(row.first(), number(cell), cell)
	}
}
