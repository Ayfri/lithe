<script>
	import { onMount } from 'svelte';
	import Card from './Card.svelte';
	import Stepper from './Stepper.svelte';
	import Ticker from './Ticker.svelte';
	import TodoItem from './TodoItem.svelte';

	let todos = $state.raw([
		{ id: 1, title: 'Write the compiler', done: true },
		{ id: 2, title: 'Test it end to end', done: false },
	]);
	let draft = $state('');
	let showDone = $state(true);
	let showTicker = $state(false);
	let step = $state(2);
	let input;
	const visible = $derived(todos.filter((todo) => showDone || !todo.done));
	const open = $derived(todos.filter((todo) => !todo.done).length);
	const progress = $derived(todos.length === 0 ? 0 : (todos.length - open) / todos.length);

	function add() {
		if (!draft.trim()) return;
		const id = Math.max(0, ...todos.map((todo) => todo.id)) + 1;
		todos = [...todos, { id, title: draft.trim(), done: false }];
		draft = '';
		input?.focus();
	}

	const toggle = (id) => (todos = todos.map((todo) => (todo.id === id ? { ...todo, done: !todo.done } : todo)));

	$effect(() => {
		const count = todos.length;
		document.title = `${count} todos`;
		return () => document.documentElement.setAttribute('data-previous-count', `${count}`);
	});

	onMount(() => {
		document.documentElement.setAttribute('data-mounted', `${input?.localName}`);
	});
</script>

<header>
	<h1>Todos</h1>
	<p>Static intro <strong>with markup</strong> &amp; entities.</p>
</header>

<Card title="Tasks">
	<form onsubmit={(e) => { e.preventDefault(); add() }}>
		<input id="draft" bind:this={input} bind:value={draft} aria-label="New task" placeholder="What next?" autocomplete="off">
		<button id="add" type="submit" disabled={!draft.trim()}>Add</button>
	</form>

	<p>
		<label><input id="show-done" type="checkbox" bind:checked={showDone}> Show done</label>
		<button id="reverse" type="button" onclick={() => (todos = todos.toReversed())}>Reverse</button>
		<button id="complete" type="button" onclick={() => (todos = todos.map((todo) => ({ ...todo, done: true })))}>Complete all</button>
	</p>

	<ul id="todos">
		{#each visible as todo (todo.id)}
			<TodoItem {todo} ontoggle={() => toggle(todo.id)} onremove={() => (todos = todos.filter((other) => other.id !== todo.id))} />
		{/each}
	</ul>

	{#if visible.length === 0}
		<p id="empty">Nothing to show.</p>
	{:else if visible.length === 1}
		<p id="summary">Only one task shown.</p>
	{:else}
		<p id="summary">{visible.length} shown, {open} left</p>
	{/if}
</Card>

<div class="bar" aria-hidden="true" style:--progress="{progress * 100}%"><span></span></div>
<p id="percent">{progress * 100}% done</p>

<Stepper bind:value={step} />
<p id="step">Step is {step}</p>

<button id="ticker" type="button" aria-pressed={showTicker} onclick={() => (showTicker = !showTicker)}>Ticker</button>
{#if showTicker}
	<Ticker />
{/if}

<table>
	<tbody>
		<tr><th>Open</th><th>Done</th></tr>
		<tr><td id="open">{open}</td><td id="done">{todos.length - open}</td></tr>
	</tbody>
</table>

<pre>{'val x = { "@literal" }'}</pre>
<article>{@html '<em>trusted</em> HTML'}</article>
<textarea id="notes" bind:value={draft}></textarea>
<footer {...{ 'data-count': `${todos.length}` }} class="foot" style:border-top-width="{todos.length}px">Footer</footer>

<style>
	.bar { height: .5rem; background: #ddd; }
	.bar span { display: block; height: 100%; width: var(--progress); background: #4f46e5; }
	#todos { padding: 0; }
	@media (width >= 640px) {
		header { text-align: center; }
	}
	:global(body) { margin: 0 auto; max-width: 40rem; }
</style>
