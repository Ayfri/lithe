<script>
	let { todo, ontoggle, onremove } = $props();
</script>

<li class={['item', { done: todo.done }]}>
	<label>
		<input type="checkbox" checked={todo.done} onchange={ontoggle}>
		<span>{todo.title}</span>
	</label>
	<button type="button" aria-label="Remove {todo.title}" onclick={onremove}>x</button>
</li>

<style>
	.done span { text-decoration: line-through; }
</style>
