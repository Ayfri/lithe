import type { JSX } from "@solidjs/web";

export default function Card(props: { title: string; children: JSX.Element }) {
	return (
		<section class="card">
			<h2>{props.title}</h2>
			{props.children}
		</section>
	);
}
