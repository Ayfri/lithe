package io.github.ayfri.lithe.compiler

/**
 * The `kotlin-browser` types of events and elements, taken from `GlobalEventHandlers` and `HtmlTagName` of version 2026.11.4. Names are relative to the
 * `web` package, everything missing is a plain `Event` or `HTMLElement`.
 */
internal object DomTypes {
	private val ELEMENTS = table(
		"a:html.HTMLAnchorElement area:html.HTMLAreaElement audio:html.HTMLAudioElement base:html.HTMLBaseElement blockquote:html.HTMLQuoteElement " +
			"body:html.HTMLBodyElement br:html.HTMLBRElement button:html.HTMLButtonElement canvas:html.HTMLCanvasElement caption:html.HTMLTableCaptionElement " +
			"col:html.HTMLTableColElement colgroup:html.HTMLTableColElement data:html.HTMLDataElement datalist:html.HTMLDataListElement del:html.HTMLModElement " +
			"details:html.HTMLDetailsElement dialog:html.HTMLDialogElement div:html.HTMLDivElement dl:html.HTMLDListElement embed:html.HTMLEmbedElement " +
			"fieldset:html.HTMLFieldSetElement form:html.HTMLFormElement h1:html.HTMLHeadingElement h2:html.HTMLHeadingElement h3:html.HTMLHeadingElement " +
			"h4:html.HTMLHeadingElement h5:html.HTMLHeadingElement h6:html.HTMLHeadingElement head:html.HTMLHeadElement hr:html.HTMLHRElement " +
			"html:html.HTMLHtmlElement iframe:html.HTMLIFrameElement img:html.HTMLImageElement input:html.HTMLInputElement ins:html.HTMLModElement " +
			"label:html.HTMLLabelElement legend:html.HTMLLegendElement li:html.HTMLLIElement link:html.HTMLLinkElement map:html.HTMLMapElement " +
			"menu:html.HTMLMenuElement meta:html.HTMLMetaElement meter:html.HTMLMeterElement object:html.HTMLObjectElement ol:html.HTMLOListElement " +
			"optgroup:html.HTMLOptGroupElement option:html.HTMLOptionElement output:html.HTMLOutputElement p:html.HTMLParagraphElement " +
			"picture:html.HTMLPictureElement pre:html.HTMLPreElement progress:html.HTMLProgressElement q:html.HTMLQuoteElement script:html.HTMLScriptElement " +
			"select:html.HTMLSelectElement selectedcontent:html.HTMLSelectedContentElement slot:components.HTMLSlotElement source:html.HTMLSourceElement " +
			"span:html.HTMLSpanElement style:html.HTMLStyleElement table:html.HTMLTableElement tbody:html.HTMLTableSectionElement td:html.HTMLTableCellElement " +
			"template:components.HTMLTemplateElement textarea:html.HTMLTextAreaElement tfoot:html.HTMLTableSectionElement th:html.HTMLTableCellElement " +
			"thead:html.HTMLTableSectionElement time:html.HTMLTimeElement title:html.HTMLTitleElement tr:html.HTMLTableRowElement track:html.HTMLTrackElement " +
			"ul:html.HTMLUListElement video:html.HTMLVideoElement",
	)

	/** The SVG elements HTML has no element of the same name as, from `SvgTagName`. */
	private val SVG_ELEMENTS = (
		"animate animateMotion animateTransform circle clipPath defs desc ellipse filter foreignObject g image line linearGradient marker mask metadata " +
			"path pattern polygon polyline radialGradient rect set stop svg switch symbol text textPath use view feBlend feColorMatrix feComponentTransfer " +
			"feComposite feConvolveMatrix feDiffuseLighting feDisplacementMap feDistantLight feDropShadow feFlood feGaussianBlur feImage feMerge " +
			"feMergeNode feMorphology feOffset fePointLight feSpecularLighting feSpotLight feTile feTurbulence"
		).split(' ').associateWith { tag ->
			val name = if (tag.startsWith("fe")) "FE" + tag.drop(2) else tag.replaceFirstChar { it.uppercase() }
			"svg.SVG${if (tag == "svg") "SVG" else name}Element"
		} + mapOf("mpath" to "svg.SVGMPathElement", "tspan" to "svg.SVGTSpanElement")

	private val MATHML_ELEMENTS = "math mfrac mi mn mo mrow mspace msqrt msub msup mtable mtd mtext mtr munder mover".split(' ').toSet()

	private val EVENTS = table(
		"abort:uievents.UIEvent animationcancel:animations.AnimationEvent animationend:animations.AnimationEvent " +
			"animationiteration:animations.AnimationEvent animationstart:animations.AnimationEvent auxclick:pointer.PointerEvent beforeinput:input.InputEvent " +
			"beforetoggle:popover.ToggleEvent blur:focus.FocusEvent click:pointer.PointerEvent command:command.CommandEvent " +
			"compositionend:input.CompositionEvent compositionstart:input.CompositionEvent compositionupdate:input.CompositionEvent " +
			"contextmenu:pointer.PointerEvent copy:clipboard.ClipboardEvent cut:clipboard.ClipboardEvent dblclick:mouse.MouseEvent drag:dnd.DragEvent " +
			"dragend:dnd.DragEvent dragenter:dnd.DragEvent dragleave:dnd.DragEvent dragover:dnd.DragEvent dragstart:dnd.DragEvent drop:dnd.DragEvent " +
			"focus:focus.FocusEvent focusin:focus.FocusEvent focusout:focus.FocusEvent " +
			"formdata:form.FormDataEvent gotpointercapture:pointer.PointerEvent input:input.InputEvent keydown:keyboard.KeyboardEvent " +
			"keyup:keyboard.KeyboardEvent lostpointercapture:pointer.PointerEvent mousedown:mouse.MouseEvent mouseenter:mouse.MouseEvent " +
			"mouseleave:mouse.MouseEvent mousemove:mouse.MouseEvent mouseout:mouse.MouseEvent mouseover:mouse.MouseEvent mouseup:mouse.MouseEvent " +
			"paste:clipboard.ClipboardEvent pointercancel:pointer.PointerEvent pointerdown:pointer.PointerEvent pointerenter:pointer.PointerEvent " +
			"pointerleave:pointer.PointerEvent pointermove:pointer.PointerEvent pointerout:pointer.PointerEvent pointerover:pointer.PointerEvent " +
			"pointerup:pointer.PointerEvent progress:events.ProgressEvent resize:uievents.UIEvent securitypolicyviolation:csp.SecurityPolicyViolationEvent " +
			"submit:form.SubmitEvent toggle:popover.ToggleEvent touchcancel:touch.TouchEvent touchend:touch.TouchEvent touchmove:touch.TouchEvent " +
			"touchstart:touch.TouchEvent transitioncancel:cssom.TransitionEvent transitionend:cssom.TransitionEvent transitionrun:cssom.TransitionEvent " +
			"transitionstart:cssom.TransitionEvent wheel:mouse.WheelEvent",
	)

	/** The events elements have an `on...` property for, which a listener writes: those of the same interfaces, `Element` and media elements. */
	private val LISTENABLE = (
		"abort animationcancel animationend animationiteration animationstart auxclick beforeinput beforematch beforetoggle blur cancel canplay " +
			"canplaythrough change click close command contextlost contextmenu contextrestored copy cuechange cut dblclick drag dragend dragenter dragleave " +
			"dragover dragstart drop durationchange emptied encrypted ended enterpictureinpicture error focus formdata fullscreenchange fullscreenerror " +
			"gotpointercapture input invalid keydown keypress keyup leavepictureinpicture load loadeddata loadedmetadata loadstart lostpointercapture " +
			"mousedown mouseenter mouseleave mousemove mouseout mouseover mouseup paste pause play playing pointercancel pointerdown pointerenter " +
			"pointerleave pointermove pointerout pointerover pointerrawupdate pointerup progress ratechange reset resize scroll scrollend " +
			"securitypolicyviolation seeked seeking select selectionchange selectstart slotchange stalled submit suspend timeupdate toggle touchcancel " +
			"touchend touchmove touchstart transitioncancel transitionend transitionrun transitionstart volumechange waiting waitingforkey wheel"
		).split(' ').toSet()

	/** The events the window and the document get that elements don't. */
	private val PAGE_EVENTS = table(
		"DOMContentLoaded:events.Event afterprint:events.Event beforeprint:events.Event beforeunload:window.BeforeUnloadEvent " +
			"hashchange:history.HashChangeEvent languagechange:events.Event message:messaging.MessageEvent<*> offline:events.Event online:events.Event " +
			"pagehide:history.PageTransitionEvent pageshow:history.PageTransitionEvent popstate:history.PopStateEvent readystatechange:events.Event " +
			"storage:storage.StorageEvent unhandledrejection:promise.PromiseRejectionEvent visibilitychange:events.Event",
	)

	/** The events browsers send but elements have no `on...` property for. */
	private val PROPERTYLESS = setOf("compositionend", "compositionstart", "compositionupdate", "focusin", "focusout")

	/** Whether elements have an `on<name>` property, which is how a listener of the event is set. Any other event takes `addEventListener`. */
	fun hasProperty(name: String) = name in LISTENABLE

	/** Whether browsers send an event called [name] to elements. */
	fun sends(name: String) = name in LISTENABLE || name in PROPERTYLESS

	/** Form controls have no element children, so an event on them targets the control itself. */
	private val OWN_TARGET = setOf("input", "select", "textarea")

	fun element(tag: String) =
		"web.${ELEMENTS[tag] ?: SVG_ELEMENTS[tag] ?: if (tag in MATHML_ELEMENTS) "mathml.MathMLElement" else "html.HTMLElement"}"

	/** An event browsers don't send is a custom one, whose `detail` the handler can read. */
	fun event(name: String) = "web.${EVENTS[name] ?: if (sends(name)) "events.Event" else "events.CustomEvent<*>"}"

	/** Whether browsers send an event called [name] to the window, the document or the body. */
	fun sendsToPage(name: String) = name in PAGE_EVENTS || sends(name)

	/** [event] for a listener of the window, the document or the body. */
	fun pageEvent(name: String) = PAGE_EVENTS[name]?.let { "web.$it" } ?: event(name)

	/** The object behind `<lithe:[target]>` and its type. */
	fun page(target: String) = when (target) {
		"window" -> "web.window.window" to "web.window.Window"
		"document" -> "web.dom.document" to "web.dom.Document"
		else -> "web.dom.document.body" to "web.html.HTMLElement"
	}

	/** The type of the `target` of an event heard on a [tag] element. */
	fun target(tag: String) = if (tag in OWN_TARGET) element(tag) else "web.events.EventTarget"

	private fun table(entries: String) = entries.split(' ').associate { it.substringBefore(':') to it.substringAfter(':') }
}
