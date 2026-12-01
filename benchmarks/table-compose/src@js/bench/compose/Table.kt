package bench.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import bench.Row
import bench.buildRows
import bench.swapped
import org.jetbrains.compose.web.attributes.ButtonType
import org.jetbrains.compose.web.attributes.type
import org.jetbrains.compose.web.dom.A
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Table
import org.jetbrains.compose.web.dom.Tbody
import org.jetbrains.compose.web.dom.Td
import org.jetbrains.compose.web.dom.Text
import org.jetbrains.compose.web.dom.Tr

/** The page of `benchmarks/table` in Compose HTML: the same ids, classes and operations, on the same rows, without the reactivity graphs. */
@Composable
fun Table() {
	var rows by remember { mutableStateOf(buildRows(1_000)) }
	var selected by remember { mutableStateOf(0) }

	Action("create1k", "Create 1,000 rows") { rows = buildRows(1_000) }
	Action("create10k", "Create 10,000 rows") { rows = buildRows(10_000) }
	Action("append", "Append 1,000 rows") { rows = rows + buildRows(1_000) }
	Action("update", "Update every 10th row") {
		rows = rows.mapIndexed { index, row -> if (index % 10 == 0) row.copy(label = row.label + " !") else row }
	}
	Action("swap", "Swap rows") { rows = rows.swapped(1, 998) }
	Action("rotate", "Last row first") { rows = rows.takeLast(1) + rows.dropLast(1) }
	Action("reverse", "Reverse") { rows = rows.asReversed().toList() }
	Action("clear", "Clear") { rows = emptyList() }

	Table {
		Tbody({ id("rows") }) {
			for (row in rows) key(row.id) {
				RowView(row, selected == row.id, { selected = row.id }) { rows = rows - row }
			}
		}
	}
}

@Composable
private fun Action(id: String, label: String, onClick: () -> Unit) {
	Button({
		id(id)
		type(ButtonType.Button)
		onClick { onClick() }
	}) { Text(label) }
}

@Composable
private fun RowView(row: Row, selected: Boolean, select: () -> Unit, remove: () -> Unit) {
	Tr({
		classes("row")
		if (selected) classes("danger")
	}) {
		Td({ classes("id") }) { Text(row.id.toString()) }
		Td { A(attrs = { classes("label"); onClick { select() } }) { Text(row.label) } }
		Td { Button({ classes("remove"); type(ButtonType.Button); onClick { remove() } }) { Text("x") } }
		Td()
	}
}
