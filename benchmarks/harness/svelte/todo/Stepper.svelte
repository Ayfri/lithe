<script>
	let { value = $bindable(0), step = 1 } = $props();
	let clicks = $state(0);
	const label = $derived(`Value ${value}`);

	function setup(element) {
		element.setAttribute('data-ready', element.localName);
		return () => element.setAttribute('data-ready', 'gone');
	}
</script>

<div class="stepper" data-clicks={clicks} style:gap="{step * 4}px" {@attach setup}>
	<button class="less" type="button" onclick={() => { value -= step; clicks++ }}>-</button>
	<output>{label}</output>
	<button class="more" type="button" onclick={() => { value += step; clicks++ }}>+</button>
</div>

<style>
	.stepper { display: flex; }
</style>
