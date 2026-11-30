<script>
	import { buildRows, swapped } from '../../rows.ts'
	import { exposeGraph } from './graphs.svelte.js'

	let rows = $state.raw(buildRows(1000))
	let selected = $state(0)
</script>

<button id="create1k" type="button" onclick={() => (rows = buildRows(1000))}>Create 1,000 rows</button>
<button id="create10k" type="button" onclick={() => (rows = buildRows(10000))}>Create 10,000 rows</button>
<button id="append" type="button" onclick={() => (rows = [...rows, ...buildRows(1000)])}>Append 1,000 rows</button>
<button id="update" type="button" onclick={() => (rows = rows.map((row, index) => (index % 10 === 0 ? { ...row, label: row.label + ' !' } : row)))}>Update every 10th row</button>
<button id="swap" type="button" onclick={() => (rows = swapped(rows, 1, 998))}>Swap rows</button>
<button id="rotate" type="button" onclick={() => (rows = [...rows.slice(-1), ...rows.slice(0, -1)])}>Last row first</button>
<button id="reverse" type="button" onclick={() => (rows = rows.toReversed())}>Reverse</button>
<button id="clear" type="button" onclick={() => (rows = [])}>Clear</button>
<input id="graph" aria-label="Graph" oninput={event => exposeGraph(event.currentTarget.value)}>

<table>
	<tbody id="rows">
		{#each rows as row (row.id)}
			<tr class={['row', selected === row.id && 'danger']}>
				<td class="id">{row.id}</td>
				<!-- The markup of the Lithe page, which follows js-framework-benchmark. -->
				<!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions, a11y_missing_attribute -->
				<td><a class="label" onclick={() => (selected = row.id)}>{row.label}</a></td>
				<td><button class="remove" type="button" onclick={() => (rows = rows.filter(other => other !== row))}>x</button></td>
				<td></td>
			</tr>
		{/each}
	</tbody>
</table>
