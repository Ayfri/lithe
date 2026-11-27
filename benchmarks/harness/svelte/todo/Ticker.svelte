<script>
	import { onMount } from 'svelte';

	let seconds = $state(0);

	onMount(() => {
		const interval = setInterval(() => seconds++, 20);
		return () => {
			clearInterval(interval);
			document.documentElement.setAttribute('data-ticker', 'stopped');
		};
	});
</script>

<p id="ticks">{seconds} ticks</p>
