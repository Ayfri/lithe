/** A piece of one line: its line and first character, 0-based, and its length. */
export type Piece = [line: number, start: number, length: number];

/**
 * The pieces that read or write what the page follows, from the semantic tokens of the server: five numbers a token, the line and start relative to the
 * one before, the length, the type and the modifiers as bits in the order of [modifiers]. Declarations aren't uses.
 */
export function reactiveUses(modifiers: readonly string[], data: Uint32Array): Piece[] {
	const reactive = 1 << modifiers.indexOf("reactive");
	const declaration = 1 << modifiers.indexOf("declaration");
	const uses: Piece[] = [];
	let line = 0;
	let start = 0;
	for (let at = 0; at < data.length; at += 5) {
		const [down = 0, right = 0, length = 0, , bits = 0] = data.subarray(at, at + 5);
		line += down;
		start = down === 0 ? start + right : right;
		if (bits & reactive && !(bits & declaration)) uses.push([line, start, length]);
	}
	return uses;
}
