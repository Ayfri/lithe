package io.github.ayfri.lithe

import web.dom.Element

/** A hydrated component tree. */
class Hydration internal constructor(private val scope: Scope, private val root: Element) {
	/** Stops every effect, runs the cleanups and removes the nodes. */
	fun dispose() {
		scope.dispose()
		root.replaceChildren()
	}
}

/**
 * Hydrates the server-rendered children of [root], an empty root is rendered from scratch. `mount` and `effect` blocks run before this returns, and
 * later state writes update the DOM in a microtask.
 */
fun hydrate(root: Element, content: context(Ui) () -> Unit): Hydration {
	val ui = DomUi(root)
	val scope = Scope()
	scope.run { content(ui) }
	ui.finishHydration()
	flush()
	return Hydration(scope, root)
}
