package website.model

import kotlinx.serialization.Serializable

/**
 * A page of the documentation: [path] is its route under `/docs/`, empty for the introduction, and [group] the heading of the sidebar it sits under.
 * [file] is its Markdown file under `markdown/docs/`: Kobweb names the page function after the file and writes its route in kebab case, so
 * `sites/devServer.md` is `/docs/sites/dev-server`.
 */
@Serializable
data class DocPage(val path: String, val title: String, val group: String) {
	val href get() = "/docs/$path"

	/** The raw Markdown of the page, a file of the site that `docsMarkdown` of `build.gradle.kts` writes: `/docs/index.md` for the introduction. */
	val markdown get() = "/docs/${path.ifEmpty { "index" }}.md"
	val file get() = if (path.isEmpty()) "index.md" else path.split('-').reduce { name, word -> name + word.replaceFirstChar { it.uppercase() } } + ".md"
}

/** The pages in reading order, which the sidebar and the previous and next links follow, and the search index of `/docs.json` covers. */
val docPages = listOf(
	DocPage("", "Introduction", "Start"),
	DocPage("getting-started", "Getting started", "Start"),
	DocPage("how-it-works", "How it works", "Start"),
	DocPage("coming-from-svelte", "Coming from Svelte", "Start"),
	DocPage("components/files", "Component files", "Components"),
	DocPage("components/markup", "Markup", "Components"),
	DocPage("components/state", "State and effects", "Components"),
	DocPage("components/events", "Events and page values", "Components"),
	DocPage("components/bindings", "Bindings", "Components"),
	DocPage("components/control-flow", "Control flow", "Components"),
	DocPage("components/async", "Loading and errors", "Components"),
	DocPage("components/children", "Children and composition", "Components"),
	DocPage("components/styles", "Styles", "Components"),
	DocPage("components/head", "Head and SEO", "Components"),
	DocPage("sites/static-sites", "Static sites", "Sites"),
	DocPage("sites/islands", "Static pages and islands", "Sites"),
	DocPage("sites/hydration", "Rendering and hydration", "Sites"),
	DocPage("sites/routing", "Routing", "Sites"),
	DocPage("sites/dev-server", "Dev server", "Sites"),
	DocPage("sites/compose", "Compose", "Sites"),
	DocPage("sites/kobweb", "Kobweb", "Sites"),
	DocPage("sites/ktor", "Ktor", "Sites"),
	DocPage("sites/deploy", "Deploying", "Sites"),
	DocPage("tooling/editors", "Editors", "Tooling"),
	DocPage("reference/errors", "Compile errors and warnings", "Reference"),
	DocPage("reference/build-errors", "Build, dev server and runtime errors", "Reference"),
	DocPage("reference/generated-code", "Generated code", "Reference"),
	DocPage("reference/runtime-api", "Runtime API", "Reference"),
	DocPage("reference/optimizations", "Optimizations", "Reference"),
	DocPage("reference/performance", "Performance", "Reference"),
)

/** What the playground sends: the content of a `.lithe` file. */
@Serializable
data class CompileRequest(val source: String)

/** A diagnostic of the compiler, [start] and [end] as offsets in the source the playground sent, lines and columns from 1. */
@Serializable
data class Problem(val start: Int, val end: Int, val line: Int, val column: Int, val message: String, val warning: Boolean)

/**
 * What the compiler wrote for the browser ([js]) and for static rendering ([jvm]), the scoped [css], and the [problems], all of them null on an error.
 * [precompiled] is true for the answer the build of the site wrote to a preset, a file of the site whose [millis] means nothing, not an answer of a server.
 */
@Serializable
data class CompileResponse(val js: String?, val jvm: String?, val css: String?, val problems: List<Problem>, val millis: Double, val precompiled: Boolean = false)

/**
 * A build of the playground: [script] is the component linked with the Lithe runtime into one ES module that renders it into `#app`, [css] its scoped
 * CSS, null without a style block. [problems] are those of the Lithe compiler, then of the Kotlin compiler placed in the `.lithe` file, and [script] is
 * null when one is an error. [millis] is the time of the build on the server.
 */
@Serializable
data class BuildResponse(val script: String?, val css: String?, val problems: List<Problem>, val millis: Double)

/** A section of the documentation that matches a search: [excerpt] is a piece of its text around the first match. */
@Serializable
data class SearchHit(val page: String, val section: String, val href: String, val excerpt: String)

/** A table of `docs/benchmarks.md`, under the heading [section], with its cells as written. */
@Serializable
data class FigureTable(val section: String, val columns: List<String>, val rows: List<List<String>>)

/** The figures of `docs/benchmarks.md`: how to read them ([note]), the machine and the versions behind each group ([setups]), and every table. */
@Serializable
data class Figures(val note: String, val setups: List<Setup>, val tables: List<FigureTable>)

/** What the figures of [sections] were measured on. */
@Serializable
data class Setup(val sections: String, val text: String)

/** A section of the documentation worth a quote, for the demo of `@await`: `/api/tips` lists them. */
@Serializable
data class Tip(val page: String, val section: String, val href: String, val text: String)
