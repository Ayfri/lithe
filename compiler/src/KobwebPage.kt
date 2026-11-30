package io.github.ayfri.lithe.compiler

/** A Kotlin file a Kobweb site gets for a component: [fileName] is what Kobweb reads the route of a page from, [code] the file. */
class KobwebPage(val fileName: String, val code: String)

/**
 * The page the component of [source] is in a Kobweb site of [group], or null when its file isn't in the package `<group>.pages` or under it. Kobweb finds the
 * pages by their `@Page` annotation in that package and takes the route from the name of the file and its folders, so `pages/Index.lithe` is `/` and
 * `pages/blog/Welcome.lithe` is `/blog/welcome`, like a `Welcome.kt` that holds a `@Page` function. The page mounts the component, which takes no required
 * prop, with `LithePage`, and the `<page />` of the file gives its route, its layout and whether `kobweb export` writes its content.
 */
fun kobwebPage(source: LitheSource, group: String): KobwebPage? {
	if (!isKobwebPage(source, group)) return null
	val name = source.componentName
	val options = source.tree.page
	val annotations = listOfNotNull(
		options?.route?.let { "@Page(${literal(it)})" } ?: "@Page",
		options?.layout?.let { "@Layout(${literal(it)})" },
	)
	val code = """
		|package ${packagePath(source)}
		|
		|import androidx.compose.runtime.Composable
		|import com.varabyte.kobweb.core.Page
		|${if (options?.layout != null) "import com.varabyte.kobweb.core.layout.Layout\n" else ""}import io.github.ayfri.lithe.kobweb.LithePage
		|
		|${annotations.joinToString("\n|")}
		|@Composable
		|fun ${name}Page() {
		|	LithePage${options?.prerender?.let { "(prerender = $it)" }.orEmpty()} { ${componentCall(source)} }
		|}
		|
	""".trimMargin()
	return KobwebPage("$name.kt", code)
}

/** Whether the file of [source] is in the package `<group>.pages` or under it, where a `<page />` belongs. */
fun isKobwebPage(source: LitheSource, group: String): Boolean {
	val pages = "$group.pages"
	return source.packageName == pages || source.packageName.startsWith("$pages.")
}

/**
 * The composable that renders the component of [source] in a composition, a Markdown page of a Kobweb site included (`{{{ .components.Counter }}}`), null
 * when the component has a required prop, which Markdown can't give. It has the name of the component, so Compose code calls `Counter()` like Lithe code
 * does, see [componentCall].
 */
fun kobwebComposable(source: LitheSource): KobwebPage? {
	if (source.tree.props.any { it.default == null && !it.rest }) return null
	val name = identifier(source.componentName)
	val code = """
		|${if (source.packageName.isEmpty()) "" else "package ${packagePath(source)}\n"}
		|import androidx.compose.runtime.Composable
		|import io.github.ayfri.lithe.compose.Lithe
		|import org.jetbrains.compose.web.attributes.AttrsScope
		|import org.w3c.dom.HTMLDivElement
		|
		|/** The component in a `div` of its own, which takes [$KOBWEB_ATTRS]. */
		|@Composable
		|fun $name($KOBWEB_ATTRS: (AttrsScope<HTMLDivElement>.() -> Unit)? = null) {
		|	Lithe(attrs) { ${componentCall(source)} }
		|}
		|
	""".trimMargin()
	return KobwebPage("${source.componentName}.composable.kt", code)
}

/** The parameter of a [kobwebComposable], which a call that names a prop to tell the component from the composable avoids. */
internal const val KOBWEB_ATTRS = "attrs"

/**
 * The call of the component of [source] without props given, where a `Ui` is there and its [kobwebComposable] may be too. Kotlin finds the two ambiguous
 * when both use defaults, and a reference to a function that takes a context isn't possible, so the call names one of the props of the component, which
 * the composable doesn't have. A component without props uses no default, so Kotlin picks it. A tag of the markup does the same, see
 * [ComponentNode.defaulted].
 */
private fun componentCall(source: LitheSource): String {
	val prop = source.tree.props.firstOrNull { it.name != KOBWEB_ATTRS }
	return "${identifier(source.componentName)}(${prop?.let { "${identifier(it.name)} = null" }.orEmpty()})"
}

private fun packagePath(source: LitheSource) = source.packageName.split('.').joinToString(".", transform = ::identifier)
