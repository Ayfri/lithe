package io.github.ayfri.lithe.lsp

/** The interfaces a browser interface inherits from, for the ones scripts reach most: elements, events and the global objects. */
private val PARENTS = mapOf(
	"Document" to "Node", "Element" to "Node", "Node" to "EventTarget", "Window" to "EventTarget",
	"HTMLElement" to "Element", "SVGElement" to "Element", "HTMLMediaElement" to "HTMLElement",
	"HTMLVideoElement" to "HTMLMediaElement", "HTMLAudioElement" to "HTMLMediaElement",
	"UIEvent" to "Event", "MouseEvent" to "UIEvent", "KeyboardEvent" to "UIEvent", "FocusEvent" to "UIEvent", "InputEvent" to "UIEvent",
	"CompositionEvent" to "UIEvent", "TouchEvent" to "UIEvent", "PointerEvent" to "MouseEvent", "WheelEvent" to "MouseEvent", "DragEvent" to "MouseEvent",
)

/** [type] and what it inherits from, the closest first. */
internal fun browserTypes(type: String): Sequence<String> = generateSequence(type) { current ->
	PARENTS[current] ?: when {
		current.startsWith("HTML") && current.endsWith("Element") -> "HTMLElement"
		current.startsWith("SVG") && current.endsWith("Element") -> "SVGElement"
		current.endsWith("Event") && current != "Event" -> "Event"
		else -> null
	}
}
