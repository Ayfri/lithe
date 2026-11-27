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

	private val EVENTS = table(
		"abort:uievents.UIEvent animationcancel:animations.AnimationEvent animationend:animations.AnimationEvent " +
			"animationiteration:animations.AnimationEvent animationstart:animations.AnimationEvent auxclick:pointer.PointerEvent beforeinput:input.InputEvent " +
			"beforetoggle:popover.ToggleEvent blur:focus.FocusEvent click:pointer.PointerEvent command:command.CommandEvent contextmenu:pointer.PointerEvent " +
			"copy:clipboard.ClipboardEvent cut:clipboard.ClipboardEvent dblclick:mouse.MouseEvent drag:dnd.DragEvent dragend:dnd.DragEvent " +
			"dragenter:dnd.DragEvent dragleave:dnd.DragEvent dragover:dnd.DragEvent dragstart:dnd.DragEvent drop:dnd.DragEvent focus:focus.FocusEvent " +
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

	/** Whether an element can have a listener of the event [name]. */
	fun hears(name: String) = name in LISTENABLE

	/** Form controls have no element children, so an event on them targets the control itself. */
	private val OWN_TARGET = setOf("input", "select", "textarea")

	fun element(tag: String) = "web.${ELEMENTS[tag] ?: "html.HTMLElement"}"

	fun event(name: String) = "web.${EVENTS[name] ?: "events.Event"}"

	/** The type of the `target` of an event heard on a [tag] element. */
	fun target(tag: String) = if (tag in OWN_TARGET) element(tag) else "web.events.EventTarget"

	private fun table(entries: String) = entries.split(' ').associate { it.substringBefore(':') to it.substringAfter(':') }
}
