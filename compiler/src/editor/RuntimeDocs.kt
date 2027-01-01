package io.github.ayfri.lithe.compiler.editor

/**
 * What a hover shows for the functions of the Lithe runtime, which no Kotlin source of an IDE documents: a signature and the sentence the runtime writes
 * above it. A component calls [AUTOMATIC] without an import, the others come from `io.github.ayfri.lithe` or `io.github.ayfri.lithe.dom`.
 */
internal object RuntimeDocs {
	/** The names every component sees. */
	val AUTOMATIC = setOf("state", "derived", "ref", "on", "untracked", "onDispose", "uniqueId", "mount", "effect")

	private const val PACKAGE = "io.github.ayfri.lithe"

	private val docs = mapOf(
		"state" to ("fun <T> state(initial: T): State<T>" to "A reactive variable: `var count by state(0)` in a component, or a top-level declaration for state shared between components."),
		"derived" to ("fun <T> derived(compute: () -> T): Derived<T>" to "A value computed from state: `val doubled by derived { count * 2 }`. A `var` by `derived` can be written, and keeps what is written until one of the values it read changes."),
		"ref" to ("fun <T> ref(): State<T?>" to "An element reference, filled by `@ref={variable}` in the browser: `var canvas by ref<HTMLCanvasElement>()`."),
		"untracked" to ("fun <T> untracked(block: () -> T): T" to "Runs the block without following what it reads: in an `effect`, a change of those values doesn't run it again."),
		"onDispose" to ("fun onDispose(cleanup: () -> Unit)" to "Runs the cleanup when what is running goes: a component or a `mount` block when it leaves the page, an `effect` also before its next run, a `@mount` block with its element."),
		"uniqueId" to ("fun uniqueId(): String" to "An id for an element, another one at each call, which hydration keeps the same as in the server HTML. It ties elements together, such as a label and its field. In a `.lithe` file, call it in the script or in an `@val`: an expression of the markup is read again, and each call gives another id."),
		"mount" to ("fun mount(block: () -> Unit)" to "Runs the block once the component is in the page, `onDispose` registers what runs when it leaves. Browser only: static rendering leaves it out."),
		"effect" to ("fun effect(block: () -> Unit)" to "Runs the block after the first render, and again after the page updates each time a value it read changes. A value read in a callback that runs later isn't followed, and `untracked` reads one without following it."),
		"matchRoute" to ("fun matchRoute(pattern: String, path: String): RouteParams?" to "The values of the `:name` segments of the pattern in the path, read by name, or null when the path isn't one of its URLs: `matchRoute(\"/blog/:slug\", \"/blog/a\")?.get(\"slug\")` is `a`. A `*` as the last segment takes the rest of the path as `*`. A captured value is decoded."),
		"navigate" to ("fun navigate(to: String, replace: Boolean = false, state: Any? = null)" to "Moves to a path, keeping the page loaded where the browser has the Navigation API, and loading it otherwise. The state is kept with the entry of the history and copied by the browser with `structuredClone`. Read it back with `navigationState`."),
		"navigationState" to ("fun <T> navigationState(): T?" to "The state the current entry of the history was given by `navigate`, a copy of it, or null when it has none: `navigationState<Int>()`."),
		"route" to ("fun Window.route(source: RouteSource = BrowserRoute): State<String>" to "`var path by window.route()`: the path of the page, which the component follows. Writing it moves to that path. Static rendering takes it as `/`. A router package is the `source`."),
	)

	/** The hover of [name] as the file of [imports] sees it, null when it isn't a name of the runtime or the file declares its own. */
	fun markdown(name: String, imports: List<String>): String? {
		val (signature, text) = docs[name] ?: return null
		val visible = name in AUTOMATIC || imports.any { it == "$PACKAGE.$name" || it == "$PACKAGE.dom.$name" || it == "$PACKAGE.*" || it == "$PACKAGE.dom.*" } ||
			name == "route"
		return if (visible) "```kotlin\n$signature\n```\n$text" else null
	}
}
