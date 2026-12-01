import { createMemo, createSignal, onCleanup } from "solid-js";

export default function Stepper(props: { value: number; onValue: (value: number) => void; step?: number }) {
	const [clicks, setClicks] = createSignal(0);
	const step = () => props.step ?? 1;
	const label = createMemo(() => `Value ${props.value}`);
	const move = (delta: number) => {
		props.onValue(props.value + delta);
		setClicks(clicks() + 1);
	};

	return (
		<div
			class="stepper"
			data-clicks={clicks()}
			style={{ gap: `${step() * 4}px` }}
			ref={(element) => {
				element.setAttribute("data-ready", element.localName);
				onCleanup(() => element.setAttribute("data-ready", "gone"));
			}}
		>
			<button class="less" type="button" onClick={() => move(-step())}>
				-
			</button>
			<output>{label()}</output>
			<button class="more" type="button" onClick={() => move(step())}>
				+
			</button>
		</div>
	);
}
