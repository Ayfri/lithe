/**
 * A declaration of the script whose type Kotlin infers, which an inlay hint shows: `val doubled by derived { }`, `var items by state(load())`. The `d` flag
 * gives where the name ends.
 */
export const INFERRED = /\b(?:val|var)\s+([A-Za-z_]\w*)\s+by\s+(?:derived|state)\b/dg;

/** The value a block declares without writing its type: `@if (val user = currentUser())`, also `@else if`, `@when` and `@await`. */
export const BLOCK_VALUE = /@(?:if|when|await|else\s+if)\s*\(\s*val\s+([A-Za-z_]\w*)\s*=(?!=)/dg;

/**
 * The type of [name] in the text of a hover of a Kotlin language server, which writes the declaration in a code block: `val doubled: Int`. Undefined when
 * the hover doesn't declare it.
 */
export function declaredType(hover: string, name: string): string | undefined {
	const match = new RegExp(`\\b(?:val|var)\\s+${name}\\s*:\\s*([^\\n=\`]+?)\\s*(?:$|\\n|=|\`|\\bby\\b)`, "m").exec(hover);
	const type = match?.[1]?.trim();
	return type && TYPE.test(type) ? type : undefined;
}

/**
 * What a type looks like: a name that starts with a capital, qualified or not, with type arguments and `?`, or a function type. The hover of a delegated
 * declaration can name a function such as `getValue` where a type would be, which is no type to show.
 */
const TYPE = /^(?:(?:[a-z_]\w*\.)*[A-Z_]\w*(?:<.*>)?\??|\(.*\)\s*->.*|\(\(.*\)\s*->.*\)\?)$/;
