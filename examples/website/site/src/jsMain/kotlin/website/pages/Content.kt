package website.pages

/** A feature of the home page, from the list of the README of the repository, with the page that tells more. */
class Feature(val title: String, val text: String, val href: String, val link: String)

val FEATURES = listOf(
	Feature(
		"HTML first",
		"Every page is complete before any JavaScript runs. A page where nothing can change ships none, and a page where only some components can hydrates those alone, as islands.",
		"/docs/sites/islands", "Static pages and islands",
	),
	Feature(
		"Fine-grained updates",
		"A component runs once, and each dynamic part of the page follows the state it reads. There is no virtual DOM.",
		"/docs/components/state", "State and effects",
	),
	Feature(
		"Plain Kotlin",
		"Props, state and handlers are Kotlin, with the typed DOM of kotlin-browser, and a client only carries what its components use.",
		"/docs/components/files", "Component files",
	),
	Feature(
		"A template language",
		"@if, @for with keys, @when, @await, @key, local @fun fragments, two-way bindings, <head> elements and scoped styles that take Kotlin values.",
		"/docs/components/control-flow", "Control flow",
	),
	Feature(
		"Routing",
		"window.route() follows the URL, matchRoute picks the content, and links move without reloading through the Navigation API where the browser has it.",
		"/docs/sites/routing", "Routing",
	),
	Feature(
		"Compose and Kobweb",
		"Components and Compose HTML composables mount each other. In a Kobweb site, a .lithe file under pages is a page, and apiData reads an API route.",
		"/docs/sites/kobweb", "Kobweb",
	),
	Feature(
		"Tooling",
		"A dev server that rebuilds on save and reloads an edit of the markup texts without a Kotlin compile, and a language server for VS Code and IntelliJ IDEA.",
		"/docs/tooling/editors", "Editors",
	),
)

val QUICK_START = """
	git clone https://github.com/Ayfri/lithe.git
	cd lithe

	# Build the example once, which fetches its libraries
	./kotlin build -m todo

	# Serve it on http://127.0.0.1:8080 and rebuild on every save
	./kotlin run -m devserver -- --module examples/todo

	# Or write the production site to build/lithe/todo/dist
	./kotlin run -m cli -- examples/todo
""".trimIndent()
