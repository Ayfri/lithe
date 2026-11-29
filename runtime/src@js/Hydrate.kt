package io.github.ayfri.lithe

import web.dom.Element

/** A hydrated component tree. */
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
 */
fun hydrate(root: Element, content: context(Ui) () -> Unit): Hydration {
	val ui = DomUi(root)
	val scope = Scope()
	building { scope.run { content(ui) } }
	ui.finishHydration()
	flush()
	return Hydration(scope, root)
}
