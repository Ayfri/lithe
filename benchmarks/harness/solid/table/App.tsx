import { createSignal, For } from "solid-js";
import { buildRows, swapped, type Row } from "../../rows.ts";
import { exposeGraph } from "./graphs.ts";

export default function App() {
	const [rows, setRows] = createSignal<readonly Row[]>(buildRows(1000));
	const [selected, setSelected] = createSignal(0);

	return (
		<>
			<button id="create1k" type="button" onClick={() => setRows(buildRows(1000))}>
				Create 1,000 rows
			</button>
			<button id="create10k" type="button" onClick={() => setRows(buildRows(10000))}>
				Create 10,000 rows
			</button>
			<button id="append" type="button" onClick={() => setRows([...rows(), ...buildRows(1000)])}>
				Append 1,000 rows
			</button>
			<button
				id="update"
				type="button"
				onClick={() => setRows(rows().map((row, index) => (index % 10 === 0 ? { ...row, label: `${row.label} !` } : row)))}
			>
				Update every 10th row
			</button>
			<button id="swap" type="button" onClick={() => setRows(swapped(rows(), 1, 998))}>
				Swap rows
			</button>
			<button id="rotate" type="button" onClick={() => setRows([...rows().slice(-1), ...rows().slice(0, -1)])}>
				Last row first
			</button>
			<button id="reverse" type="button" onClick={() => setRows(rows().toReversed())}>
				Reverse
			</button>
			<button id="clear" type="button" onClick={() => setRows([])}>
				Clear
			</button>
			<input id="graph" aria-label="Graph" onInput={(event) => exposeGraph(event.currentTarget.value)} />

			<table>
				<tbody id="rows">
					<For each={rows()} keyed={(row) => row.id}>
						{(row) => (
							<tr class={["row", selected() === row().id && "danger"]}>
								<td class="id">{row().id}</td>
								<td>
									<a class="label" onClick={() => setSelected(row().id)}>
										{row().label}
									</a>
								</td>
								<td>
									<button class="remove" type="button" onClick={() => setRows(rows().filter((other) => other.id !== row().id))}>
										x
									</button>
								</td>
								<td></td>
							</tr>
						)}
					</For>
				</tbody>
			</table>
		</>
	);
}
