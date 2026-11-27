const version = new URL(import.meta.url).searchParams.get("v")
/** The project directory, which the server writes here: the build log names files relative to it. */
const project = "{{project}}"
const events = new EventSource("/__lithe/events")
const PAGE_LOADING = Symbol("lithe-loading")
let errors
let loading
let timer
/** Ends the loading state of the browser, set while a build runs. */
let endPageLoading

events.addEventListener("hello", e => {
	if (e.data !== version) location.reload()
	/** A tab that reconnects gets the state of the server again, a build that runs is announced after this. */
	else stopLoading()
})

events.addEventListener("building", e => startLoading(Number(e.data) || undefined))

events.addEventListener("reload", () => location.reload())

events.addEventListener("css", e => {
	stopLoading()
	const names = new Set(e.data.split("\n"))
	const links = [...document.querySelectorAll('link[rel="stylesheet"]:not([data-swap])')].filter(link => names.has(new URL(link.href).pathname.split("/").pop()))
	/** No name means the build changed no served file. */
	if (!links.length && e.data) return location.reload()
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
	errors?.togglePopover(false)
})

events.addEventListener("build-error", e => {
	stopLoading()
	errors ??= layer("lithe-overlay", "auto", ERROR_STYLE)
	showErrors(errors, e.data)
	errors.togglePopover(true)
})

/**
 * Where the Navigation API exists, an intercepted reload puts the tab in its loading state, spinner and stop button included, while the page stays as it
 * is. Without it, only the indicator of [startLoading] shows.
 */
window.navigation?.addEventListener("navigate", e => {
	if (e.info !== PAGE_LOADING) return
	e.intercept({focusReset: "manual", scroll: "manual", handler: () => new Promise(resolve => endPageLoading = resolve)})
})

/** A small indicator at the top of the page, which fills up over the [expected] milliseconds the last build took. */
function startLoading(expected) {
	stopLoading()
	loading ??= layer("lithe-loading", "manual", LOADING_STYLE)
	const fill = element("div", expected ? "fill" : "fill unknown")
	const elapsed = element("span", "elapsed")
	loading.replaceChildren(fill, element("span", "", "building"), elapsed)
	const start = performance.now()
	timer = setInterval(() => {
		const time = performance.now() - start
		elapsed.textContent = `${(time / 1000).toFixed(1)} s`
		if (!expected) return
		/** Linear up to 90%, then slower and slower, because the build can take longer than the last one. */
		const ratio = time / expected
		fill.style.width = `${100 * (ratio < .9 ? ratio : 1 - .1 * Math.exp((.9 - ratio) / .1))}%`
	}, 100)
	loading.togglePopover(true)
	/** A page that is still loading shows it already. An intercepted reload clears `history.state`, so a page that holds one is left alone. */
	if (window.navigation && document.readyState === "complete" && history.state === null) {
		const {committed, finished} = navigation.reload({info: PAGE_LOADING})
		/** Both reject when the page navigates before the build ends. */
		committed.catch(() => {})
		finished.catch(() => {})
	}
}

function stopLoading() {
	clearInterval(timer)
	loading?.togglePopover(false)
	endPageLoading?.()
	endPageLoading = undefined
}

/**
 * A popover over the page in a custom element, whose shadow root keeps the styles of the app and the ones of the dev server apart. It sits outside the
 * body, where hydration never looks.
 */
function layer(tag, popover, css) {
	const host = document.createElement(tag)
	const root = host.attachShadow({mode: "open"})
	const panel = element("div", "panel")
	panel.popover = popover
	root.append(element("style", "", css), panel)
	document.documentElement.append(host)
	return panel
}

function element(tag, name = "", ...children) {
	const node = document.createElement(tag)
	if (name) node.className = name
	node.append(...children)
	return node
}

/** `src/App.lithe:12:8: message` as the Lithe compiler and a mapped Kotlin error write it, or `file:///.../Main.kt:12:8 message` from Kotlin. */
const PROBLEM = /^(warning: )?(?:file:\/\/)?(.+?\.(?:lithe|kts?)):(\d+):(\d+):? (warning: )?(.*)$/
const TIMING = /: \d+ ms$/

/** The errors and warnings of a build log, errors first. A message goes on until the next one or the next timing line. */
function problemsOf(log) {
	const problems = []
	let current
	for (const line of log.split("\n")) {
		const match = PROBLEM.exec(line)
		if (match) {
			const [, before, path, row, column, after, message] = match
			/** A file URL gives `/C:/...` on Windows. */
			const file = path.replace(/^\/(?=[A-Za-z]:)/, "")
			current = {
				file: file.startsWith(`${project}/`) ? file.slice(project.length + 1) : file,
				line: Number(row),
				column: Number(column),
				warning: Boolean(before || after),
				message,
			}
			problems.push(current)
		} else if (current && line && !TIMING.test(line)) current.message += `\n${line}`
		else current = undefined
	}
	return problems.sort((a, b) => a.warning - b.warning)
}

/** A file outside of the project has an absolute path, the others are relative to it. */
const isAbsolute = file => /^(\/|[A-Za-z]:)/.test(file)

function editorLinks({file, line, column}) {
	const path = isAbsolute(file) ? file : `${project}/${file}`
	const links = [link("VS Code", `vscode://file${path.startsWith("/") ? "" : "/"}${encodeURI(path)}:${line}:${column}`)]
	if (!isAbsolute(file)) {
		/** The JetBrains Toolbox opens it in the project of that name. IntelliJ counts the lines and columns of these links from 0. */
		const query = new URLSearchParams({project: project.split("/").pop(), path: `${file}:${line - 1}:${column - 1}`})
		links.unshift(link("IDEA", `jetbrains://idea/navigate/reference?${query}`))
	}
	return links
}

function link(label, href) {
	const node = element("a", "action", label)
	node.href = href
	return node
}

function button(label, onClick) {
	const node = element("button", "action", label)
	node.type = "button"
	node.onclick = onClick
	return node
}

/** The clipboard only exists in a secure context, which the page isn't when another machine opens it over the network. */
function copyButton(label, text) {
	if (!navigator.clipboard) return ""
	const node = button(label, async () => {
		await navigator.clipboard.writeText(text)
		node.textContent = "Copied"
		setTimeout(() => node.textContent = label, 1500)
	})
	return node
}

const describe = ({file, line, column, message}) => `${file}:${line}:${column}: ${message}`

function showErrors(panel, log) {
	const problems = problemsOf(log)
	const count = (amount, noun) => amount ? `${amount} ${noun}${amount > 1 ? "s" : ""}` : ""
	const warnings = problems.filter(problem => problem.warning).length
	const summary = [count(problems.length - warnings, "error"), count(warnings, "warning")].filter(Boolean).join(", ")
	/** A failure without a place, like an exception during static rendering, only shows in the log. */
	const placeless = !problems.some(problem => !problem.warning)
	const close = button("Close (Esc)", () => panel.togglePopover(false))
	const header = element(
		"header",
		"",
		element("b", "", "Build failed"),
		element("span", "summary", summary),
		element("span", "actions", copyButton("Copy all", placeless ? log : problems.map(describe).join("\n")), close),
	)
	const list = element("ol", "", ...problems.map(problem => {
		const {file, line, column, warning, message} = problem
		const severity = warning ? "warning" : "error"
		const path = element("span", "path", `${file}:${line}:${column}`)
		const actions = element("span", "actions", ...editorLinks(problem), copyButton("Copy", describe(problem)))
		return element("li", severity, element("div", "place", element("span", "severity", severity), path, actions), element("pre", "", message))
	}))
	const details = element("details", "", element("summary", "", "Full log"), element("pre", "", log))
	details.open = placeless
	panel.replaceChildren(header, element("main", "", list, details))
}

/** Both look like the output of a tool: one monospace font, hairlines, and color only to tell an error from a warning. */
const BASE = `
:host { all: initial }
.panel { margin: auto; padding: 0; color: #d6d6d6; background: #111; font: 13px/1.6 ui-monospace, "Cascadia Code", Consolas, monospace }
`

/** Each panel sets its border in one rule: Dark Reader repeats the color rules of a sheet after it, which would undo a later override. */
const ERROR_STYLE = `${BASE}
.panel { inset: 0; width: min(76rem, 94vw); height: fit-content; max-height: 90vh; overflow: hidden; border: 1px solid #383838; font-size: 14px }
.panel:popover-open { display: flex; flex-direction: column }
.panel::backdrop { background: rgb(0 0 0 / .7) }
header, li, details { padding: .8rem 1.25rem }
header, li { border-bottom: 1px solid #262626 }
header, .place { display: flex; flex-wrap: wrap; align-items: baseline; gap: 1ch }
.summary { color: #8a8a8a }
.actions { display: flex; gap: 2ch; margin-left: auto }
.action { font: inherit; color: #8a8a8a; text-decoration: none; background: none; border: 0; padding: 0; cursor: pointer }
.action:hover, .action:focus-visible { color: #fff; text-decoration: underline }
main { overflow: auto }
ol { list-style: none; margin: 0; padding: 0 }
.severity { color: #ff6b6b }
.warning .severity { color: #d9a525 }
.path { color: #fff; overflow-wrap: anywhere }
pre { margin: .3rem 0 0; font: inherit; white-space: pre-wrap; overflow-wrap: anywhere }
summary { cursor: pointer; color: #8a8a8a }
details pre { color: #aaa }
`

/** The page stays visible and usable, the indicator takes no pointer event. Its background is the progress bar. */
const LOADING_STYLE = `${BASE}
.panel { inset: 8px 0 auto 0; margin: 0 auto; width: 15rem; height: fit-content; overflow: hidden; pointer-events: none; isolation: isolate;
	border: 1px solid #383838 }
.panel:popover-open { display: flex; justify-content: space-between; padding: .15rem .6rem }
.fill { position: absolute; inset: 0 auto 0 0; z-index: -1; width: 0; background: #333; transition: width .1s linear }
.fill.unknown { width: 30%; animation: slide 1.2s linear infinite }
.elapsed { color: #aaa; font-variant-numeric: tabular-nums }
@keyframes slide { from { translate: -100% 0 } to { translate: 340% 0 } }
@media (prefers-reduced-motion: reduce) { .fill { transition: none } .fill.unknown { width: 100%; animation: none } }
`
