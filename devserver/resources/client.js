const version = new URL(import.meta.url).searchParams.get("v")
const events = new EventSource("/__lithe/events")
let overlay

events.addEventListener("hello", e => {
	if (e.data !== version) location.reload()
})

events.addEventListener("reload", () => location.reload())

events.addEventListener("css", e => {
	const names = new Set(e.data.split("\n"))
	const links = [...document.querySelectorAll('link[rel="stylesheet"]:not([data-swap])')].filter(link => names.has(new URL(link.href).pathname.split("/").pop()))
	if (!links.length) return location.reload()
	for (const link of links) {
		/** A swap that has not loaded yet is dropped and redone, so an edit made during it is never lost and no stylesheet is duplicated. */
		link.swap?.remove()
		const next = link.cloneNode()
		const url = new URL(link.href)
		url.searchParams.set("t", Date.now())
		next.href = url
		next.dataset.swap = ""
		next.onload = () => {
			link.remove()
			delete next.dataset.swap
		}
		link.swap = next
		link.after(next)
	}
	overlay?.hidePopover()
})

events.addEventListener("build-error", e => {
	if (!overlay) {
		overlay = document.createElement("lithe-overlay")
		overlay.popover = "auto"
		overlay.style.cssText = "font:13px/1.4 monospace;white-space:pre-wrap;overflow:auto;max-width:90vw;max-height:90vh;padding:1rem;color:#f5f5f5;background:#1e1e1e;border:2px solid #e5484d"
		document.documentElement.append(overlay)
	}
	overlay.textContent = e.data
	overlay.showPopover()
})
