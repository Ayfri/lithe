import { createEffect, createMemo, createSignal, For, Match, onSettled, Show, Switch } from "solid-js";
import Card from "./Card.tsx";
import Stepper from "./Stepper.tsx";
import Ticker from "./Ticker.tsx";
import TodoItem, { type Todo } from "./TodoItem.tsx";

export default function App() {
	const [todos, setTodos] = createSignal<readonly Todo[]>([
		{ id: 1, title: "Write the compiler", done: true },
		{ id: 2, title: "Test it end to end", done: false },
	]);
	const [draft, setDraft] = createSignal("");
	const [showDone, setShowDone] = createSignal(true);
	const [showTicker, setShowTicker] = createSignal(false);
	const [step, setStep] = createSignal(2);
	let input!: HTMLInputElement;
	const visible = createMemo(() => todos().filter((todo) => showDone() || !todo.done));
	const open = createMemo(() => todos().filter((todo) => !todo.done).length);
	const progress = createMemo(() => (todos().length === 0 ? 0 : (todos().length - open()) / todos().length));

	function add() {
		if (!draft().trim()) return;
		const id = Math.max(0, ...todos().map((todo) => todo.id)) + 1;
		setTodos([...todos(), { id, title: draft().trim(), done: false }]);
		setDraft("");
		input.focus();
	}

	const toggle = (id: number) => setTodos(todos().map((todo) => (todo.id === id ? { ...todo, done: !todo.done } : todo)));

	createEffect(
		() => todos().length,
		(count) => {
			document.title = `${count} todos`;
			return () => document.documentElement.setAttribute("data-previous-count", `${count}`);
		},
	);

	onSettled(() => document.documentElement.setAttribute("data-mounted", input.localName));

	return (
		<>
			<header>
				<h1>Todos</h1>
				<p>
					Static intro <strong>with markup</strong> &amp; entities.
				</p>
			</header>

			<Card title="Tasks">
				<form
					onSubmit={(event) => {
						event.preventDefault();
						add();
					}}
				>
					<input
						id="draft"
						ref={input}
						value={draft()}
						onInput={(event) => setDraft(event.currentTarget.value)}
						aria-label="New task"
						placeholder="What next?"
						autocomplete="off"
					/>
					<button id="add" type="submit" disabled={!draft().trim()}>
						Add
					</button>
				</form>

				<p>
					<label>
						<input id="show-done" type="checkbox" checked={showDone()} onChange={(event) => setShowDone(event.currentTarget.checked)} /> Show done
					</label>
					<button id="reverse" type="button" onClick={() => setTodos(todos().toReversed())}>
						Reverse
					</button>
					<button id="complete" type="button" onClick={() => setTodos(todos().map((todo) => ({ ...todo, done: true })))}>
						Complete all
					</button>
				</p>

				<ul id="todos">
					<For each={visible()} keyed={(todo) => todo.id}>
						{(todo) => (
							<TodoItem
								todo={todo()}
								ontoggle={() => toggle(todo().id)}
								onremove={() => setTodos(todos().filter((other) => other.id !== todo().id))}
							/>
						)}
					</For>
				</ul>

				<Switch>
					<Match when={visible().length === 0}>
						<p id="empty">Nothing to show.</p>
					</Match>
					<Match when={visible().length === 1}>
						<p id="summary">Only one task shown.</p>
					</Match>
					<Match when={true}>
						<p id="summary">
							{visible().length} shown, {open()} left
						</p>
					</Match>
				</Switch>
			</Card>

			<div class="bar" aria-hidden="true" style={{ "--progress": `${progress() * 100}%` }}>
				<span></span>
			</div>
			<p id="percent">{progress() * 100}% done</p>

			<Stepper value={step()} onValue={setStep} />
			<p id="step">Step is {step()}</p>

			<button id="ticker" type="button" aria-pressed={showTicker() ? "true" : "false"} onClick={() => setShowTicker(!showTicker())}>
				Ticker
			</button>
			<Show when={showTicker()}>
				<Ticker />
			</Show>

			<table>
				<tbody>
					<tr>
						<th>Open</th>
						<th>Done</th>
					</tr>
					<tr>
						<td id="open">{open()}</td>
						<td id="done">{todos().length - open()}</td>
					</tr>
				</tbody>
			</table>

			<pre>{'val x = { "@literal" }'}</pre>
			<article innerHTML="<em>trusted</em> HTML"></article>
			<textarea id="notes" value={draft()} onInput={(event) => setDraft(event.currentTarget.value)}></textarea>
			<footer data-count={`${todos().length}`} class="foot" style={{ "border-top-width": `${todos().length}px` }}>
				Footer
			</footer>
		</>
	);
}
