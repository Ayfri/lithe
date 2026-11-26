package io.github.ayfri.lithe.compiler

/** A `.lithe` component file, the input of the compiler, which turns it into a generated `.kt` source holding one `@Composable` function. */
data class LitheSource(val path: String, val text: String) {
	/** `Counter.lithe` gives the component `Counter`, like a `.svelte` file name gives its component name. */
	val componentName = path.substringAfterLast('/').substringAfterLast('\\').removeSuffix(".lithe")
}
