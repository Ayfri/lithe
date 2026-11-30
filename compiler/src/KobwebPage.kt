package io.github.ayfri.lithe.compiler

/** The Kotlin file that makes a component a page of a Kobweb site: [fileName] is what Kobweb reads the route from, [code] the page. */
class KobwebPage(val fileName: String, val code: String)

/**
 * The page the component of [source] is in a Kobweb site of [group], or null when its file isn't in the package `<group>.pages` or under it. Kobweb finds the
 * pages by their `@Page` annotation in that package and takes the route from the name of the file and its folders, so `pages/Index.lithe` is `/` and
 * `pages/blog/Welcome.lithe` is `/blog/welcome`, like a `Welcome.kt` that holds a `@Page` function. The page mounts the component, which takes no required
 * prop, with `Lithe`.
 */
fun kobwebPage(source: LitheSource, group: String): KobwebPage? {
	val pages = "$group.pages"
	if (source.packageName != pages && !source.packageName.startsWith("$pages.")) return null
	val name = source.componentName
	val code = """
		|package ${source.packageName.split('.').joinToString(".", transform = ::identifier)}
		|
		|import androidx.compose.runtime.Composable
		|import com.varabyte.kobweb.core.Page
		|import io.github.ayfri.lithe.compose.Lithe
		|
		|@Page
		|@Composable
		|fun ${name}Page() {
		|	Lithe { ${identifier(name)}() }
		|}
		|
	""".trimMargin()
	return KobwebPage("$name.kt", code)
}
