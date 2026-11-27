<script>
	let { title, children } = $props();
</script>

<section class="card">
	<h2>{title}</h2>
	{@render children()}
</section>

<style>
	.card { border: 1px solid #ccc; padding: 1rem; }
	h2 { margin-top: 0; }
</style>
