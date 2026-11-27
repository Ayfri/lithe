package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.Attribute
import io.github.ayfri.lithe.compiler.ComponentNode
import io.github.ayfri.lithe.compiler.Diagnostics
import io.github.ayfri.lithe.compiler.DomTypes
import io.github.ayfri.lithe.compiler.ElementNode
import io.github.ayfri.lithe.compiler.EventAttr
import io.github.ayfri.lithe.compiler.KotlinScanner
import io.github.ayfri.lithe.compiler.Node
import io.github.ayfri.lithe.compiler.Span
import io.github.ayfri.lithe.compiler.ThisAttr
import io.github.ayfri.lithe.compiler.withChildren

/**
 * A listener or a `@mount` block of an element, whose parameter has the [type] the element and the event give. [event] is null for `@mount`, and [params]
 * is null when the block names its parameter `it`.
 */
internal class Listener(val event: String?, val type: String, val params: Span?, val body: Span)

private val PAGE_LISTENER = Regex("(?<![\\w.])(window|document)\\s*\\.\\s*(on\\w+)\\s*(\\{)")
private val PARAMETER = Regex("\\s*([A-Za-z_]\\w*(?:\\s*:\\s*[\\w.<>?]+)?)\\s*->")

/** The `window.onkeydown { }` blocks of the file, whose parameter has the type the listener function of the runtime declares. */
internal fun pageListeners(index: FileIndex): List<Listener> {
	val content = index.file.content
	val scanner = KotlinScanner(content, Diagnostics(index.file.source))
	return PAGE_LISTENER.findAll(content).mapNotNull { match ->
		val (target, function) = match.destructured
		val receiver = target.replaceFirstChar(Char::uppercaseChar)
		val signature = Regex("fun $receiver\\.$function\\(handler: \\((\\w+)\\)")
		val type = index.project.kotlin.firstNotNullOfOrNull { signature.find(it.file.content) }?.groupValues?.get(1) ?: return@mapNotNull null
		val open = match.groups[3]!!.range.first
		val close = scanner.closing(open).takeIf { it >= 0 } ?: return@mapNotNull null
		val parameter = PARAMETER.matchAt(content, open + 1)
		val params = parameter?.groups?.get(1)?.let { Span(it.range.first, it.range.last + 1) }
		Listener(function.removePrefix("on"), type, params, Span(parameter?.range?.last?.plus(1) ?: (open + 1), close))
	}.toList()
}

/** The listeners and `@mount` blocks of the elements of [file], whose DOM types Lithe knows. A component decides what it gives its callbacks. */
internal fun listeners(file: EditorFile): List<Listener> {
	val found = ArrayList<Listener>()
	fun read(attributes: List<Attribute>, tag: String) {
		for (attribute in attributes) when (attribute) {
			is EventAttr -> found += Listener(attribute.event, DomTypes.event(attribute.event), attribute.params?.span, attribute.body.span)
			is ThisAttr -> if (attribute.params != null) {
				/** The `it` of a block without parameter shares the span of its body. */
				found += Listener(null, DomTypes.element(tag), attribute.params.span.takeIf { it != attribute.body.span }, attribute.body.span)
			}
			else -> Unit
		}
	}

	fun walk(nodes: List<Node>) {
		for (node in nodes) {
			if (node is ElementNode) read(node.attributes, node.tag)
			if (node is ComponentNode) node.fills.forEach { walk(it.children) }
			node.withChildren { it.also(::walk) }
		}
	}

	walk(parsed(file.source).markup)
	return found
}
