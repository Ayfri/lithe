package io.github.ayfri.lithe

import web.dom.Element

/** A hydrated component tree, which [hydrate] returns. [dispose] takes it down. */
class Hydration internal constructor(private val scope: Scope, private val root: Element) {
	/** Stops every effect, runs the cleanups and removes the nodes, then throws the first failure of a cleanup. */
	fun dispose() {
		try {
			scope.dispose()
		} finally {
			root.replaceChildren()
		}
	}
}

/**
 * Hydrates the server-rendered children of [root], an empty root is rendered from scratch. `mount` and `effect` blocks run before this returns, and
 * later state writes update the DOM in a microtask. A text, an attribute or a block that fails keeps its place and the rest of the page is hydrated:
 * the first failure is thrown once the page is up, and what failed runs again when the state it read changes.
 *
 * A [root] without children is rendered from scratch, so the same call serves a page rendered at build time and one that isn't. It can be called for
 * several roots, and [Hydration.dispose] stops one of them.
 *
 * ```kotlin
 * fun main() {
 * 	hydrate(document.getElementById(ElementId("app"))!!) { Counter() }
 * }
 * ```
 *
 * See [Rendering and hydration](https://lithe.ayfri.com/docs/sites/hydration).
 *
 * @param root the element whose children the server rendered.
 * @param content the component to run against them.
 * @return the handle that takes the page down.
 */
fun hydrate(root: Element, content: context(Ui) () -> Unit): Hydration {
	val ui = DomUi(root)
	val scope = Scope()
	building { scope.run { content(ui) } }
	ui.finishHydration()
	flush()
	return Hydration(scope, root)
}
