/*
 * Generated from kotlin-browser 2026.11.5 by `EventListenersTest` of the builder, which rewrites it with `UPDATE_GOLDENS` set.
 * `window.onkeydown { }` listens until what is running goes, see `addListener`. The `onkeydown` property of the wrappers
 * stays: an assignment sets it, a block calls these functions.
 */
@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.github.ayfri.lithe.dom

import io.github.ayfri.lithe.addListener
import web.animations.AnimationEvent
import web.clipboard.ClipboardEvent
import web.command.CommandEvent
import web.csp.SecurityPolicyViolationEvent
import web.cssom.TransitionEvent
import web.device.DeviceMotionEvent
import web.device.DeviceOrientationEvent
import web.dnd.DragEvent
import web.dom.Document
import web.dom.Element
import web.events.Event
import web.focus.FocusEvent
import web.form.FormDataEvent
import web.form.SubmitEvent
import web.gamepad.GamepadEvent
import web.history.HashChangeEvent
import web.history.PageTransitionEvent
import web.history.PopStateEvent
import web.html.HTMLElement
import web.input.CompositionEvent
import web.input.InputEvent
import web.keyboard.KeyboardEvent
import web.messaging.MessageEvent
import web.mouse.MouseEvent
import web.mouse.WheelEvent
import web.pip.PictureInPictureEvent
import web.pointer.PointerEvent
import web.popover.ToggleEvent
import web.promise.PromiseRejectionEvent
import web.storage.StorageEvent
import web.touch.TouchEvent
import web.viewtransition.PageRevealEvent
import web.viewtransition.PageSwapEvent
import web.window.BeforeUnloadEvent
import web.window.Window
import web.xr.XRSessionEvent

fun Window.onDOMContentLoaded(handler: (Event) -> Unit) = addListener("DOMContentLoaded", handler)

fun Window.onabort(handler: (Event) -> Unit) = addListener("abort", handler)

fun Window.onafterprint(handler: (Event) -> Unit) = addListener("afterprint", handler)

fun Window.onanimationcancel(handler: (AnimationEvent) -> Unit) = addListener("animationcancel", handler)

fun Window.onanimationend(handler: (AnimationEvent) -> Unit) = addListener("animationend", handler)

fun Window.onanimationiteration(handler: (AnimationEvent) -> Unit) = addListener("animationiteration", handler)

fun Window.onanimationstart(handler: (AnimationEvent) -> Unit) = addListener("animationstart", handler)

fun Window.onauxclick(handler: (PointerEvent) -> Unit) = addListener("auxclick", handler)

fun Window.onbeforeinput(handler: (InputEvent) -> Unit) = addListener("beforeinput", handler)

fun Window.onbeforematch(handler: (Event) -> Unit) = addListener("beforematch", handler)

fun Window.onbeforeprint(handler: (Event) -> Unit) = addListener("beforeprint", handler)

fun Window.onbeforeunload(handler: (BeforeUnloadEvent) -> Unit) = addListener("beforeunload", handler)

fun Window.onbeforexrselect(handler: (XRSessionEvent) -> Unit) = addListener("beforexrselect", handler)

fun Window.onblur(handler: (FocusEvent) -> Unit) = addListener("blur", handler)

fun Window.oncancel(handler: (Event) -> Unit) = addListener("cancel", handler)

fun Window.onchange(handler: (Event) -> Unit) = addListener("change", handler)

fun Window.onclick(handler: (PointerEvent) -> Unit) = addListener("click", handler)

fun Window.oncompositionend(handler: (CompositionEvent) -> Unit) = addListener("compositionend", handler)

fun Window.oncompositionstart(handler: (CompositionEvent) -> Unit) = addListener("compositionstart", handler)

fun Window.oncompositionupdate(handler: (CompositionEvent) -> Unit) = addListener("compositionupdate", handler)

fun Window.oncontextmenu(handler: (PointerEvent) -> Unit) = addListener("contextmenu", handler)

fun Window.oncopy(handler: (ClipboardEvent) -> Unit) = addListener("copy", handler)

fun Window.oncut(handler: (ClipboardEvent) -> Unit) = addListener("cut", handler)

fun Window.ondblclick(handler: (MouseEvent) -> Unit) = addListener("dblclick", handler)

fun Window.ondevicemotion(handler: (DeviceMotionEvent) -> Unit) = addListener("devicemotion", handler)

fun Window.ondeviceorientation(handler: (DeviceOrientationEvent) -> Unit) = addListener("deviceorientation", handler)

fun Window.ondeviceorientationabsolute(handler: (DeviceOrientationEvent) -> Unit) = addListener("deviceorientationabsolute", handler)

fun Window.ondrag(handler: (DragEvent) -> Unit) = addListener("drag", handler)

fun Window.ondragend(handler: (DragEvent) -> Unit) = addListener("dragend", handler)

fun Window.ondragenter(handler: (DragEvent) -> Unit) = addListener("dragenter", handler)

fun Window.ondragleave(handler: (DragEvent) -> Unit) = addListener("dragleave", handler)

fun Window.ondragover(handler: (DragEvent) -> Unit) = addListener("dragover", handler)

fun Window.ondragstart(handler: (DragEvent) -> Unit) = addListener("dragstart", handler)

fun Window.ondrop(handler: (DragEvent) -> Unit) = addListener("drop", handler)

fun Window.onenterpictureinpicture(handler: (PictureInPictureEvent) -> Unit) = addListener("enterpictureinpicture", handler)

fun Window.onerror(handler: (Event) -> Unit) = addListener("error", handler)

fun Window.onfocus(handler: (FocusEvent) -> Unit) = addListener("focus", handler)

fun Window.onfocusin(handler: (FocusEvent) -> Unit) = addListener("focusin", handler)

fun Window.onfocusout(handler: (FocusEvent) -> Unit) = addListener("focusout", handler)

fun Window.onformdata(handler: (FormDataEvent) -> Unit) = addListener("formdata", handler)

fun Window.onfullscreenchange(handler: (Event) -> Unit) = addListener("fullscreenchange", handler)

fun Window.onfullscreenerror(handler: (Event) -> Unit) = addListener("fullscreenerror", handler)

fun Window.ongamepadconnected(handler: (GamepadEvent) -> Unit) = addListener("gamepadconnected", handler)

fun Window.ongamepaddisconnected(handler: (GamepadEvent) -> Unit) = addListener("gamepaddisconnected", handler)

fun Window.ongotpointercapture(handler: (PointerEvent) -> Unit) = addListener("gotpointercapture", handler)

fun Window.onhashchange(handler: (HashChangeEvent) -> Unit) = addListener("hashchange", handler)

fun Window.oninput(handler: (InputEvent) -> Unit) = addListener("input", handler)

fun Window.onkeydown(handler: (KeyboardEvent) -> Unit) = addListener("keydown", handler)

fun Window.onkeypress(handler: (KeyboardEvent) -> Unit) = addListener("keypress", handler)

fun Window.onkeyup(handler: (KeyboardEvent) -> Unit) = addListener("keyup", handler)

fun Window.onlanguagechange(handler: (Event) -> Unit) = addListener("languagechange", handler)

fun Window.onleavepictureinpicture(handler: (PictureInPictureEvent) -> Unit) = addListener("leavepictureinpicture", handler)

fun Window.onload(handler: (Event) -> Unit) = addListener("load", handler)

fun Window.onlostpointercapture(handler: (PointerEvent) -> Unit) = addListener("lostpointercapture", handler)

fun Window.onmessage(handler: (MessageEvent<JsAny?>) -> Unit) = addListener("message", handler)

fun Window.onmessageerror(handler: (MessageEvent<JsAny?>) -> Unit) = addListener("messageerror", handler)

fun Window.onmousedown(handler: (MouseEvent) -> Unit) = addListener("mousedown", handler)

fun Window.onmouseenter(handler: (MouseEvent) -> Unit) = addListener("mouseenter", handler)

fun Window.onmouseleave(handler: (MouseEvent) -> Unit) = addListener("mouseleave", handler)

fun Window.onmousemove(handler: (MouseEvent) -> Unit) = addListener("mousemove", handler)

fun Window.onmouseout(handler: (MouseEvent) -> Unit) = addListener("mouseout", handler)

fun Window.onmouseover(handler: (MouseEvent) -> Unit) = addListener("mouseover", handler)

fun Window.onmouseup(handler: (MouseEvent) -> Unit) = addListener("mouseup", handler)

fun Window.onoffline(handler: (Event) -> Unit) = addListener("offline", handler)

fun Window.ononline(handler: (Event) -> Unit) = addListener("online", handler)

fun Window.onpagehide(handler: (PageTransitionEvent) -> Unit) = addListener("pagehide", handler)

fun Window.onpagereveal(handler: (PageRevealEvent) -> Unit) = addListener("pagereveal", handler)

fun Window.onpageshow(handler: (PageTransitionEvent) -> Unit) = addListener("pageshow", handler)

fun Window.onpageswap(handler: (PageSwapEvent) -> Unit) = addListener("pageswap", handler)

fun Window.onpaste(handler: (ClipboardEvent) -> Unit) = addListener("paste", handler)

fun Window.onpointercancel(handler: (PointerEvent) -> Unit) = addListener("pointercancel", handler)

fun Window.onpointerdown(handler: (PointerEvent) -> Unit) = addListener("pointerdown", handler)

fun Window.onpointerenter(handler: (PointerEvent) -> Unit) = addListener("pointerenter", handler)

fun Window.onpointerleave(handler: (PointerEvent) -> Unit) = addListener("pointerleave", handler)

fun Window.onpointermove(handler: (PointerEvent) -> Unit) = addListener("pointermove", handler)

fun Window.onpointerout(handler: (PointerEvent) -> Unit) = addListener("pointerout", handler)

fun Window.onpointerover(handler: (PointerEvent) -> Unit) = addListener("pointerover", handler)

fun Window.onpointerrawupdate(handler: (PointerEvent) -> Unit) = addListener("pointerrawupdate", handler)

fun Window.onpointerup(handler: (PointerEvent) -> Unit) = addListener("pointerup", handler)

fun Window.onpopstate(handler: (PopStateEvent) -> Unit) = addListener("popstate", handler)

fun Window.onrejectionhandled(handler: (PromiseRejectionEvent) -> Unit) = addListener("rejectionhandled", handler)

fun Window.onreset(handler: (Event) -> Unit) = addListener("reset", handler)

fun Window.onresize(handler: (Event) -> Unit) = addListener("resize", handler)

fun Window.onscroll(handler: (Event) -> Unit) = addListener("scroll", handler)

fun Window.onscrollend(handler: (Event) -> Unit) = addListener("scrollend", handler)

fun Window.onsecuritypolicyviolation(handler: (SecurityPolicyViolationEvent) -> Unit) = addListener("securitypolicyviolation", handler)

fun Window.onselect(handler: (Event) -> Unit) = addListener("select", handler)

fun Window.onselectionchange(handler: (Event) -> Unit) = addListener("selectionchange", handler)

fun Window.onselectstart(handler: (Event) -> Unit) = addListener("selectstart", handler)

fun Window.onslotchange(handler: (Event) -> Unit) = addListener("slotchange", handler)

fun Window.onstorage(handler: (StorageEvent) -> Unit) = addListener("storage", handler)

fun Window.onsubmit(handler: (SubmitEvent) -> Unit) = addListener("submit", handler)

fun Window.ontouchcancel(handler: (TouchEvent) -> Unit) = addListener("touchcancel", handler)

fun Window.ontouchend(handler: (TouchEvent) -> Unit) = addListener("touchend", handler)

fun Window.ontouchmove(handler: (TouchEvent) -> Unit) = addListener("touchmove", handler)

fun Window.ontouchstart(handler: (TouchEvent) -> Unit) = addListener("touchstart", handler)

fun Window.ontransitioncancel(handler: (TransitionEvent) -> Unit) = addListener("transitioncancel", handler)

fun Window.ontransitionend(handler: (TransitionEvent) -> Unit) = addListener("transitionend", handler)

fun Window.ontransitionrun(handler: (TransitionEvent) -> Unit) = addListener("transitionrun", handler)

fun Window.ontransitionstart(handler: (TransitionEvent) -> Unit) = addListener("transitionstart", handler)

fun Window.onunhandledrejection(handler: (PromiseRejectionEvent) -> Unit) = addListener("unhandledrejection", handler)

fun Window.onunload(handler: (Event) -> Unit) = addListener("unload", handler)

fun Window.onvisibilitychange(handler: (Event) -> Unit) = addListener("visibilitychange", handler)

fun Window.onwheel(handler: (WheelEvent) -> Unit) = addListener("wheel", handler)

fun Document.onDOMContentLoaded(handler: (Event) -> Unit) = addListener("DOMContentLoaded", handler)

fun Document.onanimationcancel(handler: (AnimationEvent) -> Unit) = addListener("animationcancel", handler)

fun Document.onanimationend(handler: (AnimationEvent) -> Unit) = addListener("animationend", handler)

fun Document.onanimationiteration(handler: (AnimationEvent) -> Unit) = addListener("animationiteration", handler)

fun Document.onanimationstart(handler: (AnimationEvent) -> Unit) = addListener("animationstart", handler)

fun Document.onauxclick(handler: (PointerEvent) -> Unit) = addListener("auxclick", handler)

fun Document.onbeforeinput(handler: (InputEvent) -> Unit) = addListener("beforeinput", handler)

fun Document.onbeforematch(handler: (Event) -> Unit) = addListener("beforematch", handler)

fun Document.onbeforexrselect(handler: (XRSessionEvent) -> Unit) = addListener("beforexrselect", handler)

fun Document.oncancel(handler: (Event) -> Unit) = addListener("cancel", handler)

fun Document.onchange(handler: (Event) -> Unit) = addListener("change", handler)

fun Document.onclick(handler: (PointerEvent) -> Unit) = addListener("click", handler)

fun Document.oncompositionend(handler: (CompositionEvent) -> Unit) = addListener("compositionend", handler)

fun Document.oncompositionstart(handler: (CompositionEvent) -> Unit) = addListener("compositionstart", handler)

fun Document.oncompositionupdate(handler: (CompositionEvent) -> Unit) = addListener("compositionupdate", handler)

fun Document.oncontextmenu(handler: (PointerEvent) -> Unit) = addListener("contextmenu", handler)

fun Document.oncopy(handler: (ClipboardEvent) -> Unit) = addListener("copy", handler)

fun Document.oncut(handler: (ClipboardEvent) -> Unit) = addListener("cut", handler)

fun Document.ondblclick(handler: (MouseEvent) -> Unit) = addListener("dblclick", handler)

fun Document.ondrag(handler: (DragEvent) -> Unit) = addListener("drag", handler)

fun Document.ondragend(handler: (DragEvent) -> Unit) = addListener("dragend", handler)

fun Document.ondragenter(handler: (DragEvent) -> Unit) = addListener("dragenter", handler)

fun Document.ondragleave(handler: (DragEvent) -> Unit) = addListener("dragleave", handler)

fun Document.ondragover(handler: (DragEvent) -> Unit) = addListener("dragover", handler)

fun Document.ondragstart(handler: (DragEvent) -> Unit) = addListener("dragstart", handler)

fun Document.ondrop(handler: (DragEvent) -> Unit) = addListener("drop", handler)

fun Document.onenterpictureinpicture(handler: (PictureInPictureEvent) -> Unit) = addListener("enterpictureinpicture", handler)

fun Document.onfocusin(handler: (FocusEvent) -> Unit) = addListener("focusin", handler)

fun Document.onfocusout(handler: (FocusEvent) -> Unit) = addListener("focusout", handler)

fun Document.onformdata(handler: (FormDataEvent) -> Unit) = addListener("formdata", handler)

fun Document.onfullscreenchange(handler: (Event) -> Unit) = addListener("fullscreenchange", handler)

fun Document.onfullscreenerror(handler: (Event) -> Unit) = addListener("fullscreenerror", handler)

fun Document.ongotpointercapture(handler: (PointerEvent) -> Unit) = addListener("gotpointercapture", handler)

fun Document.oninput(handler: (InputEvent) -> Unit) = addListener("input", handler)

fun Document.onkeydown(handler: (KeyboardEvent) -> Unit) = addListener("keydown", handler)

fun Document.onkeypress(handler: (KeyboardEvent) -> Unit) = addListener("keypress", handler)

fun Document.onkeyup(handler: (KeyboardEvent) -> Unit) = addListener("keyup", handler)

fun Document.onleavepictureinpicture(handler: (PictureInPictureEvent) -> Unit) = addListener("leavepictureinpicture", handler)

fun Document.onload(handler: (Event) -> Unit) = addListener("load", handler)

fun Document.onlostpointercapture(handler: (PointerEvent) -> Unit) = addListener("lostpointercapture", handler)

fun Document.onmousedown(handler: (MouseEvent) -> Unit) = addListener("mousedown", handler)

fun Document.onmouseenter(handler: (MouseEvent) -> Unit) = addListener("mouseenter", handler)

fun Document.onmouseleave(handler: (MouseEvent) -> Unit) = addListener("mouseleave", handler)

fun Document.onmousemove(handler: (MouseEvent) -> Unit) = addListener("mousemove", handler)

fun Document.onmouseout(handler: (MouseEvent) -> Unit) = addListener("mouseout", handler)

fun Document.onmouseover(handler: (MouseEvent) -> Unit) = addListener("mouseover", handler)

fun Document.onmouseup(handler: (MouseEvent) -> Unit) = addListener("mouseup", handler)

fun Document.onpaste(handler: (ClipboardEvent) -> Unit) = addListener("paste", handler)

fun Document.onpointercancel(handler: (PointerEvent) -> Unit) = addListener("pointercancel", handler)

fun Document.onpointerdown(handler: (PointerEvent) -> Unit) = addListener("pointerdown", handler)

fun Document.onpointerenter(handler: (PointerEvent) -> Unit) = addListener("pointerenter", handler)

fun Document.onpointerleave(handler: (PointerEvent) -> Unit) = addListener("pointerleave", handler)

fun Document.onpointerlockchange(handler: (Event) -> Unit) = addListener("pointerlockchange", handler)

fun Document.onpointerlockerror(handler: (Event) -> Unit) = addListener("pointerlockerror", handler)

fun Document.onpointermove(handler: (PointerEvent) -> Unit) = addListener("pointermove", handler)

fun Document.onpointerout(handler: (PointerEvent) -> Unit) = addListener("pointerout", handler)

fun Document.onpointerover(handler: (PointerEvent) -> Unit) = addListener("pointerover", handler)

fun Document.onpointerrawupdate(handler: (PointerEvent) -> Unit) = addListener("pointerrawupdate", handler)

fun Document.onpointerup(handler: (PointerEvent) -> Unit) = addListener("pointerup", handler)

fun Document.onreadystatechange(handler: (Event) -> Unit) = addListener("readystatechange", handler)

fun Document.onreset(handler: (Event) -> Unit) = addListener("reset", handler)

fun Document.onresume(handler: (Event) -> Unit) = addListener("resume", handler)

fun Document.onscroll(handler: (Event) -> Unit) = addListener("scroll", handler)

fun Document.onscrollend(handler: (Event) -> Unit) = addListener("scrollend", handler)

fun Document.onsecuritypolicyviolation(handler: (SecurityPolicyViolationEvent) -> Unit) = addListener("securitypolicyviolation", handler)

fun Document.onselect(handler: (Event) -> Unit) = addListener("select", handler)

fun Document.onselectionchange(handler: (Event) -> Unit) = addListener("selectionchange", handler)

fun Document.onselectstart(handler: (Event) -> Unit) = addListener("selectstart", handler)

fun Document.onslotchange(handler: (Event) -> Unit) = addListener("slotchange", handler)

fun Document.onsubmit(handler: (SubmitEvent) -> Unit) = addListener("submit", handler)

fun Document.ontouchcancel(handler: (TouchEvent) -> Unit) = addListener("touchcancel", handler)

fun Document.ontouchend(handler: (TouchEvent) -> Unit) = addListener("touchend", handler)

fun Document.ontouchmove(handler: (TouchEvent) -> Unit) = addListener("touchmove", handler)

fun Document.ontouchstart(handler: (TouchEvent) -> Unit) = addListener("touchstart", handler)

fun Document.ontransitioncancel(handler: (TransitionEvent) -> Unit) = addListener("transitioncancel", handler)

fun Document.ontransitionend(handler: (TransitionEvent) -> Unit) = addListener("transitionend", handler)

fun Document.ontransitionrun(handler: (TransitionEvent) -> Unit) = addListener("transitionrun", handler)

fun Document.ontransitionstart(handler: (TransitionEvent) -> Unit) = addListener("transitionstart", handler)

fun Document.onunload(handler: (Event) -> Unit) = addListener("unload", handler)

fun Document.onvisibilitychange(handler: (Event) -> Unit) = addListener("visibilitychange", handler)

fun Document.onwheel(handler: (WheelEvent) -> Unit) = addListener("wheel", handler)

fun Element.onabort(handler: (Event) -> Unit) = addListener("abort", handler)

fun Element.onanimationcancel(handler: (AnimationEvent) -> Unit) = addListener("animationcancel", handler)

fun Element.onanimationend(handler: (AnimationEvent) -> Unit) = addListener("animationend", handler)

fun Element.onanimationiteration(handler: (AnimationEvent) -> Unit) = addListener("animationiteration", handler)

fun Element.onanimationstart(handler: (AnimationEvent) -> Unit) = addListener("animationstart", handler)

fun Element.onauxclick(handler: (PointerEvent) -> Unit) = addListener("auxclick", handler)

fun Element.onbeforeinput(handler: (InputEvent) -> Unit) = addListener("beforeinput", handler)

fun Element.onbeforexrselect(handler: (XRSessionEvent) -> Unit) = addListener("beforexrselect", handler)

fun Element.onblur(handler: (FocusEvent) -> Unit) = addListener("blur", handler)

fun Element.onclick(handler: (PointerEvent) -> Unit) = addListener("click", handler)

fun Element.oncompositionend(handler: (CompositionEvent) -> Unit) = addListener("compositionend", handler)

fun Element.oncompositionstart(handler: (CompositionEvent) -> Unit) = addListener("compositionstart", handler)

fun Element.oncompositionupdate(handler: (CompositionEvent) -> Unit) = addListener("compositionupdate", handler)

fun Element.oncontextmenu(handler: (PointerEvent) -> Unit) = addListener("contextmenu", handler)

fun Element.oncopy(handler: (ClipboardEvent) -> Unit) = addListener("copy", handler)

fun Element.oncut(handler: (ClipboardEvent) -> Unit) = addListener("cut", handler)

fun Element.ondblclick(handler: (MouseEvent) -> Unit) = addListener("dblclick", handler)

fun Element.ondrag(handler: (DragEvent) -> Unit) = addListener("drag", handler)

fun Element.ondragend(handler: (DragEvent) -> Unit) = addListener("dragend", handler)

fun Element.ondragenter(handler: (DragEvent) -> Unit) = addListener("dragenter", handler)

fun Element.ondragleave(handler: (DragEvent) -> Unit) = addListener("dragleave", handler)

fun Element.ondragover(handler: (DragEvent) -> Unit) = addListener("dragover", handler)

fun Element.ondragstart(handler: (DragEvent) -> Unit) = addListener("dragstart", handler)

fun Element.ondrop(handler: (DragEvent) -> Unit) = addListener("drop", handler)

fun Element.onerror(handler: (Event) -> Unit) = addListener("error", handler)

fun Element.onfocus(handler: (FocusEvent) -> Unit) = addListener("focus", handler)

fun Element.onfocusin(handler: (FocusEvent) -> Unit) = addListener("focusin", handler)

fun Element.onfocusout(handler: (FocusEvent) -> Unit) = addListener("focusout", handler)

fun Element.onfullscreenchange(handler: (Event) -> Unit) = addListener("fullscreenchange", handler)

fun Element.onfullscreenerror(handler: (Event) -> Unit) = addListener("fullscreenerror", handler)

fun Element.ongotpointercapture(handler: (PointerEvent) -> Unit) = addListener("gotpointercapture", handler)

fun Element.oninput(handler: (InputEvent) -> Unit) = addListener("input", handler)

fun Element.onkeydown(handler: (KeyboardEvent) -> Unit) = addListener("keydown", handler)

fun Element.onkeypress(handler: (KeyboardEvent) -> Unit) = addListener("keypress", handler)

fun Element.onkeyup(handler: (KeyboardEvent) -> Unit) = addListener("keyup", handler)

fun Element.onload(handler: (Event) -> Unit) = addListener("load", handler)

fun Element.onlostpointercapture(handler: (PointerEvent) -> Unit) = addListener("lostpointercapture", handler)

fun Element.onmousedown(handler: (MouseEvent) -> Unit) = addListener("mousedown", handler)

fun Element.onmouseenter(handler: (MouseEvent) -> Unit) = addListener("mouseenter", handler)

fun Element.onmouseleave(handler: (MouseEvent) -> Unit) = addListener("mouseleave", handler)

fun Element.onmousemove(handler: (MouseEvent) -> Unit) = addListener("mousemove", handler)

fun Element.onmouseout(handler: (MouseEvent) -> Unit) = addListener("mouseout", handler)

fun Element.onmouseover(handler: (MouseEvent) -> Unit) = addListener("mouseover", handler)

fun Element.onmouseup(handler: (MouseEvent) -> Unit) = addListener("mouseup", handler)

fun Element.onpaste(handler: (ClipboardEvent) -> Unit) = addListener("paste", handler)

fun Element.onpointercancel(handler: (PointerEvent) -> Unit) = addListener("pointercancel", handler)

fun Element.onpointerdown(handler: (PointerEvent) -> Unit) = addListener("pointerdown", handler)

fun Element.onpointerenter(handler: (PointerEvent) -> Unit) = addListener("pointerenter", handler)

fun Element.onpointerleave(handler: (PointerEvent) -> Unit) = addListener("pointerleave", handler)

fun Element.onpointermove(handler: (PointerEvent) -> Unit) = addListener("pointermove", handler)

fun Element.onpointerout(handler: (PointerEvent) -> Unit) = addListener("pointerout", handler)

fun Element.onpointerover(handler: (PointerEvent) -> Unit) = addListener("pointerover", handler)

fun Element.onpointerrawupdate(handler: (PointerEvent) -> Unit) = addListener("pointerrawupdate", handler)

fun Element.onpointerup(handler: (PointerEvent) -> Unit) = addListener("pointerup", handler)

fun Element.onscroll(handler: (Event) -> Unit) = addListener("scroll", handler)

fun Element.onscrollend(handler: (Event) -> Unit) = addListener("scrollend", handler)

fun Element.onsecuritypolicyviolation(handler: (SecurityPolicyViolationEvent) -> Unit) = addListener("securitypolicyviolation", handler)

fun Element.onselect(handler: (Event) -> Unit) = addListener("select", handler)

fun Element.onselectionchange(handler: (Event) -> Unit) = addListener("selectionchange", handler)

fun Element.onselectstart(handler: (Event) -> Unit) = addListener("selectstart", handler)

fun Element.ontouchcancel(handler: (TouchEvent) -> Unit) = addListener("touchcancel", handler)

fun Element.ontouchend(handler: (TouchEvent) -> Unit) = addListener("touchend", handler)

fun Element.ontouchmove(handler: (TouchEvent) -> Unit) = addListener("touchmove", handler)

fun Element.ontouchstart(handler: (TouchEvent) -> Unit) = addListener("touchstart", handler)

fun Element.ontransitioncancel(handler: (TransitionEvent) -> Unit) = addListener("transitioncancel", handler)

fun Element.ontransitionend(handler: (TransitionEvent) -> Unit) = addListener("transitionend", handler)

fun Element.ontransitionrun(handler: (TransitionEvent) -> Unit) = addListener("transitionrun", handler)

fun Element.ontransitionstart(handler: (TransitionEvent) -> Unit) = addListener("transitionstart", handler)

fun Element.onunload(handler: (Event) -> Unit) = addListener("unload", handler)

fun Element.onwheel(handler: (WheelEvent) -> Unit) = addListener("wheel", handler)

fun HTMLElement.onbeforematch(handler: (Event) -> Unit) = addListener("beforematch", handler)

fun HTMLElement.onbeforetoggle(handler: (ToggleEvent) -> Unit) = addListener("beforetoggle", handler)

fun HTMLElement.onblur(handler: (FocusEvent) -> Unit) = addListener("blur", handler)

fun HTMLElement.oncommand(handler: (CommandEvent) -> Unit) = addListener("command", handler)

fun HTMLElement.onerror(handler: (Event) -> Unit) = addListener("error", handler)

fun HTMLElement.onfocus(handler: (FocusEvent) -> Unit) = addListener("focus", handler)

fun HTMLElement.onload(handler: (Event) -> Unit) = addListener("load", handler)

fun HTMLElement.onwheel(handler: (WheelEvent) -> Unit) = addListener("wheel", handler)
