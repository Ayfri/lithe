package website.components.layouts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.varabyte.kobweb.core.PageContext
import com.varabyte.kobweb.core.layout.Layout
import com.varabyte.kobweb.navigation.Anchor
import kotlinx.browser.document
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.attributes.placeholder
import org.jetbrains.compose.web.dom.A
import org.jetbrains.compose.web.dom.Article
import org.jetbrains.compose.web.dom.Aside
import org.jetbrains.compose.web.dom.B
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Input
import org.jetbrains.compose.web.dom.Li
import org.jetbrains.compose.web.dom.Nav
import org.jetbrains.compose.web.dom.Ol
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.TagElement
import org.jetbrains.compose.web.dom.Text
import org.jetbrains.compose.web.dom.Ul
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLLinkElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.HTMLTextAreaElement
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent
import web.http.fetch
import web.http.text
import web.navigator.navigator
import website.components.BrandMark
import website.components.LucideIcon
import website.components.Toc
import website.launch
import website.model.DocPage
import website.model.docPages
import website.pause

/** Where a page of the documentation is written, for its link to edit it. */
private const val SOURCES = "https://github.com/Ayfri/lithe/blob/main/examples/website/site/src/jsMain/resources/markdown/docs/"

/** The pages whose title the sidebar prefixes with the mark of the tool it is about, by [DocPage.path]. */
private val MARKS = mapOf("sites/kobweb" to "kobweb", "sites/ktor" to "ktor", "sites/compose" to "compose", "tooling/editors" to "intellij")

/** The pages of `pages/docs`, which Kobweb writes from the Markdown of the documentation: the sidebar, the page, its outline and the pages around it. */
@Layout(".components.layouts.SiteLayout")
@Composable
fun DocsLayout(ctx: PageContext, content: @Composable () -> Unit) {
	val path = ctx.route.path.removePrefix("/docs").trim('/')
	val index = docPages.indexOfFirst { it.path == path }
	val page = docPages.getOrNull(index)
	val previous = page?.let { docPages.getOrNull(index - 1) }
	val next = page?.let { docPages.getOrNull(index + 1) }
	var query by remember { mutableStateOf("") }
	var filter by remember { mutableStateOf<HTMLInputElement?>(null) }
	LaunchedEffect(page) { document.title = "${page?.title ?: "Documentation"} - Lithe" }
	DisposableEffect(page) {
		val alternate = page?.let {
			(document.createElement("link") as HTMLLinkElement).apply {
				rel = "alternate"
				type = "text/markdown"
				href = it.markdown
			}
		}
		alternate?.let { document.head?.appendChild(it) }
		onDispose { alternate?.remove() }
	}
	DisposableEffect(ctx.router, previous, next, filter) {
		val listener = { event: Event ->
			val key = event as KeyboardEvent
			if (!key.modified() && !typing()) when (key.key) {
				"[" -> previous?.let { ctx.router.navigateTo(it.href) }
				"]" -> next?.let { ctx.router.navigateTo(it.href) }
				"f" -> filter?.let {
					key.preventDefault()
					it.focus()
				}
			}
		}
		document.addEventListener("keydown", listener)
		onDispose { document.removeEventListener("keydown", listener) }
	}
	Div({ classes("docs") }) {
		Aside({ classes("docs-sidebar") }) {
			/** The button only shows on narrow screens, where the sidebar sits above the page, folded until it is asked for. */
			var open by remember(path) { mutableStateOf(false) }
			Button({
				classes("docs-menu")
				attr("aria-expanded", "$open")
				onClick { open = !open }
			}) {
				Text(page?.title ?: "Documentation")
				Span { Text(if (open) "Close" else "Menu") }
			}
			Nav({ attr("aria-label", "Documentation"); if (open) classes("open") }) {
				Div({ classes("docs-filter") }) {
					LucideIcon("search")
					Input(InputType.Search) {
						placeholder("Filter pages")
						attr("aria-label", "Filter the pages")
						value(query)
						onInput { query = it.value }
						ref {
							filter = it
							onDispose { filter = null }
						}
					}
					Kbd("F")
				}
				val needle = query.trim()
				val shown = docPages.filter { it.title.contains(needle, ignoreCase = true) }
				for ((group, pages) in shown.groupBy { it.group }) {
					P({ classes("group") }) { Text(group) }
					Ul {
						for (entry in pages) Li {
							Anchor(entry.href, attrs = { if (entry == page) attr("aria-current", "page") }) {
								MARKS[entry.path]?.let { BrandMark(it) }
								Title(entry.title, needle)
							}
						}
					}
				}
				if (shown.isEmpty()) P({ classes("none") }) { Text("No page matches.") }
			}
		}
		Article({ classes("prose") }) {
			if (page != null) Div({ classes("docs-head") }) {
				Ol {
					Li { Anchor("/docs/") { Text("Docs") } }
					Li { Text(page.group) }
				}
				Span({ classes("actions") }) {
					var copied by remember(path) { mutableStateOf(false) }
					Button({
						classes("copy")
						onClick {
							launch {
								val markdown = fetch(page.markdown).use { response ->
									check(response.value.ok) { "${page.markdown} answered ${response.value.status}." }
									response.value.text()
								}
								navigator.clipboard.writeTextAsync(markdown)
								copied = true
								pause(1600)
								copied = false
							}
						}
					}) {
						if (copied) LucideIcon("check") else LucideIcon("copy")
						Text(if (copied) "Copied" else "Copy as Markdown")
					}
					A(SOURCES + page.file) {
						LucideIcon("square-pen")
						Text("Edit on GitHub")
					}
					Span({ classes("hint") }) {
						Kbd("[")
						Kbd("]")
						Text("to change page")
					}
				}
			}
			content()
			if (page != null) Nav({ classes("docs-pager"); attr("aria-label", "Pages around this one") }) {
				previous?.let { Pager(it, next = false) }
				next?.let { Pager(it, next = true) }
			}
		}
		Aside({ classes("docs-toc") }) {
			/** A new outline for each page, since the component reads the headings once it mounts. */
			key(ctx.route.path) { Toc() }
		}
	}
}

@Composable
private fun Pager(page: DocPage, next: Boolean) {
	Anchor(page.href, attrs = { classes(if (next) "next" else "previous") }) {
		Span {
			if (next) {
				Text("Next")
				Kbd("]")
				LucideIcon("arrow-right")
			} else {
				LucideIcon("arrow-left")
				Kbd("[")
				Text("Previous")
			}
		}
		B { Text(page.title) }
	}
}

/** A page title with the part that matches the [needle] of the filter marked, nothing marked when the filter is empty. */
@Composable
private fun Title(title: String, needle: String) {
	val start = title.indexOf(needle, ignoreCase = true)
	val end = start + needle.length
	if (needle.isEmpty()) Text(title) else {
		Text(title.substring(0, start))
		TagElement<HTMLElement>("mark", null) { Text(title.substring(start, end)) }
		Text(title.substring(end))
	}
}

/** Compose HTML has no `<kbd>`. */
@Composable
private fun Kbd(key: String) = TagElement<HTMLElement>("kbd", null) { Text(key) }

/** True when a modifier makes the key a shortcut of the browser. AltGr, which types `[` on some layouts, reports Ctrl and Alt and doesn't count. */
private fun KeyboardEvent.modified() = metaKey || (ctrlKey || altKey) && !getModifierState("AltGraph")

/** True when the focus is in a field, where the keys type text. */
private fun typing(): Boolean {
	val focus = document.activeElement as? HTMLElement ?: return false
	return focus.isContentEditable || focus is HTMLInputElement || focus is HTMLTextAreaElement || focus is HTMLSelectElement
}
