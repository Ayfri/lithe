package website.components.layouts

import androidx.compose.runtime.Composable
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
import org.jetbrains.compose.web.dom.A
import org.jetbrains.compose.web.dom.Article
import org.jetbrains.compose.web.dom.Aside
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.H2
import org.jetbrains.compose.web.dom.Li
import org.jetbrains.compose.web.dom.Nav
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.B
import org.jetbrains.compose.web.dom.Text
import org.jetbrains.compose.web.dom.Ul
import website.components.Toc
import website.model.DocPage
import website.model.docPages

/** Where a page of the documentation is written, for its link to edit it. */
private const val SOURCES = "https://github.com/Ayfri/lithe/blob/main/examples/website/site/src/jsMain/resources/markdown/docs/"

/** The pages of `pages/docs`, which Kobweb writes from the Markdown of the documentation: the sidebar, the page, its outline and the pages around it. */
@Layout(".components.layouts.SiteLayout")
@Composable
fun DocsLayout(ctx: PageContext, content: @Composable () -> Unit) {
	val path = ctx.route.path.removePrefix("/docs").trim('/')
	val index = docPages.indexOfFirst { it.path == path }
	val page = docPages.getOrNull(index)
	LaunchedEffect(page) { document.title = "${page?.title ?: "Documentation"} - Lithe" }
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
				for ((group, pages) in docPages.groupBy { it.group }) {
					H2 { Text(group) }
					Ul { for (entry in pages) Li { Anchor(entry.href, attrs = { if (entry == page) attr("aria-current", "page") }) { Text(entry.title) } } }
				}
			}
		}
		Article({ classes("prose") }) {
			content()
			if (page != null) {
				Nav({ classes("docs-pager"); attr("aria-label", "Pages around this one") }) {
					docPages.getOrNull(index - 1)?.let { Pager(it, "Previous", "previous") }
					docPages.getOrNull(index + 1)?.let { Pager(it, "Next", "next") }
				}
				P({ classes("docs-edit") }) { A(SOURCES + page.file) { Text("Edit this page on GitHub") } }
			}
		}
		Aside({ classes("docs-toc") }) {
			/** A new outline for each page, since the component reads the headings once it mounts. */
			key(ctx.route.path) { Toc() }
		}
	}
}

@Composable
private fun Pager(page: DocPage, label: String, kind: String) {
	Anchor(page.href, attrs = { classes(kind) }) {
		Span { Text(label) }
		B { Text(page.title) }
	}
}
