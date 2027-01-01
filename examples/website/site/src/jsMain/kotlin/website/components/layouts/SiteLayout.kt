package website.components.layouts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.varabyte.kobweb.core.PageContext
import com.varabyte.kobweb.core.layout.Layout
import com.varabyte.kobweb.navigation.Anchor
import com.varabyte.kobweb.navigation.Router
import kotlinx.browser.document
import kotlinx.browser.window
import org.jetbrains.compose.web.dom.A
import org.jetbrains.compose.web.dom.B
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Footer
import org.jetbrains.compose.web.dom.Header
import org.jetbrains.compose.web.dom.Main
import org.jetbrains.compose.web.dom.Nav
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.Element
import org.w3c.dom.HTMLAnchorElement
import org.w3c.dom.events.Event
import org.w3c.dom.events.MouseEvent
import org.w3c.dom.url.URL
import website.components.HeaderTools
import website.components.Logo
import website.components.LucideIcon

private class Section(val href: String, val label: String, val prefix: String = href, val soon: Boolean = false)

private val sections = listOf(
	Section("/docs/", "Docs", "/docs"),
	Section("/examples", "Examples"),
	Section("/playground", "Playground", soon = true),
	Section("/performance", "Performance"),
)

/**
 * The frame of every page: the header with the search and the theme, which are Lithe components in this Compose layout, and the footer. The links that
 * Lithe components and Markdown pages write are plain `<a>`, which load a whole page, so a click on one that stays on the site goes through the router of
 * Kobweb instead, like its `Anchor` does.
 */
@Layout
@Composable
fun SiteLayout(ctx: PageContext, content: @Composable () -> Unit) {
	val path = ctx.route.path
	DisposableEffect(ctx.router) {
		val listener = { event: Event -> followLink(event as MouseEvent, ctx.router) }
		document.addEventListener("click", listener)
		onDispose { document.removeEventListener("click", listener) }
	}
	Header({ classes("site-header") }) {
		Div({ classes("bar") }) {
			Anchor("/", attrs = { classes("brand"); attr("aria-label", "Lithe, home") }) {
				Logo({ classes("mark") })
				Text("lithe")
			}
			Nav({ classes("site-nav"); attr("aria-label", "Site") }) {
				for (section in sections) if (section.soon) Span({ classes("soon"); attr("aria-disabled", "true"); attr("title", "Coming soon") }) {
						Text(section.label)
						Span({ classes("badge") }) { Text("Soon") }
					} else Anchor(section.href, attrs = {
					if (path.startsWith(section.prefix)) attr("aria-current", "page")
				}) { Text(section.label) }
			}
			HeaderTools({ classes("tools") })
		}
	}
	Main({ classes("site-main") }) { content() }
	Footer({ classes("site-footer") }) {
		Div({ classes("bar") }) {
			Div({ classes("about") }) {
				Anchor("/", attrs = { classes("brand"); attr("aria-label", "Lithe, home") }) {
					Logo({ classes("mark") })
					Text("lithe")
				}
				P { Text("Kotlin components, rendered to HTML at build time. Still experimental, licensed under Apache 2.0.") }
				P({ classes("credit") }) {
					Text("Built with ")
					Span({ classes("love"); attr("role", "img"); attr("aria-label", "love") }) { LucideIcon("heart") }
					Text(" by ")
					A("https://ayfri.com") { Text("Ayfri") }
				}
			}
			for ((title, links) in footerLinks) Nav({ attr("aria-label", title) }) {
				B { Text(title) }
				for ((label, href) in links) if (href == "/playground") Span({ classes("soon"); attr("aria-disabled", "true"); attr("title", "Coming soon") }) {
						Text("$label (soon)")
					} else A(href) { Text(label) }
			}
		}
	}
}

private val footerLinks = listOf(
	"Learn" to listOf("Getting started" to "/docs/getting-started", "How it works" to "/docs/how-it-works", "Examples" to "/examples"),
	"Reference" to listOf("Compile errors and warnings" to "/docs/reference/errors", "Runtime API" to "/docs/reference/runtime-api", "Performance" to "/performance"),
	"Project" to listOf(
		"GitHub" to "https://github.com/Ayfri/lithe",
		"Changelog" to "https://github.com/Ayfri/lithe/releases",
		"This site's sources" to "https://github.com/Ayfri/lithe/tree/main/examples/website",
		"Playground" to "/playground",
		"Legal notice" to "/legal-notice",
	),
)

/** Moves to the link [event] clicked through [router] when it is a plain left click on a page of the site that isn't a file or a jump within the page. */
private fun followLink(event: MouseEvent, router: Router) {
	if (event.defaultPrevented || event.button.toInt() != 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return
	val link = (event.target as? Element)?.closest("a[href]") as? HTMLAnchorElement ?: return
	if (link.target.isNotEmpty() || link.hasAttribute("download")) return
	val url = URL(link.href)
	if (url.origin != window.location.origin || '.' in url.pathname.substringAfterLast('/')) return
	if (url.pathname == window.location.pathname && url.search == window.location.search && url.hash.isNotEmpty()) return
	event.preventDefault()
	router.navigateTo(url.pathname + url.search + url.hash)
}
