package io.github.ayfri.lithe

import androidx.compose.runtime.AbstractApplier

internal class HtmlApplier(root: HtmlElement) : AbstractApplier<HtmlNode>(root) {
	private val children get() = (current as HtmlElement).children

	override fun insertTopDown(index: Int, instance: HtmlNode) {
		children.add(index, instance)
	}

	override fun insertBottomUp(index: Int, instance: HtmlNode) {}

	override fun remove(index: Int, count: Int) {
		children.remove(index, count)
	}

	override fun move(from: Int, to: Int, count: Int) {
		children.move(from, to, count)
	}

	override fun onClear() {
		(root as HtmlElement).children.clear()
	}
}
