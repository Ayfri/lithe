export type Todo = { id: number; title: string; done: boolean };

export default function TodoItem(props: { todo: Todo; ontoggle: () => void; onremove: () => void }) {
	return (
		<li class={{ item: true, done: props.todo.done }}>
			<label>
				<input type="checkbox" checked={props.todo.done} onChange={props.ontoggle} />
				<span>{props.todo.title}</span>
			</label>
			<button type="button" aria-label={`Remove ${props.todo.title}`} onClick={props.onremove}>
				x
			</button>
		</li>
	);
}
