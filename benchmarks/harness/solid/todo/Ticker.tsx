import { createSignal, onSettled } from "solid-js";

export default function Ticker() {
	const [seconds, setSeconds] = createSignal(0);

	onSettled(() => {
		const interval = setInterval(() => setSeconds((value) => value + 1), 20);
		return () => {
			clearInterval(interval);
			document.documentElement.setAttribute("data-ticker", "stopped");
		};
	});

	return <p id="ticks">{seconds()} ticks</p>;
}
