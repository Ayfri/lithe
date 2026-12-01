package website.pages

/** A feature of the home page, with the page that tells more and the name of its icon in `Lucide.kt`. */
class Feature(val title: String, val text: String, val href: String, val link: String, val icon: String)

val FEATURES = listOf(
	Feature(
		"Static stays static",
		"Pages are finished HTML before any script runs. Nothing interactive on a page? It ships no JavaScript. Just a search box? Only the search box wakes up, as an island.",
		"/docs/sites/islands", "Static pages and islands", "file-code",
	),
	Feature(
		"Updates in place",
		"Your component runs once. When a value changes, only the text or attribute that reads it updates. No virtual DOM, no diffing.",
		"/docs/components/state", "State and effects", "zap",
	),
	Feature(
		"Just Kotlin",
		"Props, state and handlers are plain Kotlin, with the typed DOM of kotlin-browser. The client only carries what its components use.",
		"/docs/components/files", "Component files", "braces",
	),
	Feature(
		"A real template language",
		"@if, @for with keys, @when, @await, @key, local @fun fragments, two-way bindings, <head> tags and scoped styles that take Kotlin values.",
		"/docs/components/control-flow", "Control flow", "layout-template",
	),
	Feature(
		"Routing built in",
		"window.route() follows the URL and matchRoute picks what to show. Links move without a reload, through the Navigation API where the browser has it.",
		"/docs/sites/routing", "Routing", "route",
	),
	Feature(
		"Friends with Compose",
		"Lithe components and Compose HTML composables mount each other. In a Kobweb site, a .lithe file under pages is a page, and apiData reads an API route.",
		"/docs/sites/kobweb", "Kobweb", "puzzle",
	),
	Feature(
		"Tooling that keeps up",
		"A dev server that rebuilds on save and swaps markup text edits without a Kotlin compile, plus a language server for VS Code and IntelliJ IDEA.",
		"/docs/tooling/editors", "Editors", "wrench",
	),
	Feature(
		"Measured, not promised",
		"Bundle size and load times are measured against Svelte, Solid and Compose on every change that can move them, and published as they come.",
		"/performance", "Performance", "gauge",
	),
)

val QUICK_START = """
	git clone https://github.com/Ayfri/lithe.git
	cd lithe

	# Build the example once, it fetches its libraries
	./kotlin build -m todo

	# Serve it on http://127.0.0.1:8080, rebuilt on every save
	./kotlin run -m devserver -- --module examples/todo

	# Or write the production site to build/lithe/todo/dist
	./kotlin run -m cli -- examples/todo
""".trimIndent()

/** The version the install section shows, the first one published to Maven Central. */
const val LITHE_VERSION = "0.1.0"

/** A way to add Lithe to a project, for the install section of the home page: the [file] it goes in, its [code] and the name of its mark in `Brands.kt`. */
class InstallMethod(val label: String, val brand: String, val file: String, val language: String, val code: String)

val INSTALL_METHODS = listOf(
	InstallMethod(
		"Gradle (Kotlin)", "gradle-color", "build.gradle.kts", "kotlin",
		"""
		plugins {
			// Compiles the .lithe files of the project
			id("io.github.ayfri.lithe") version "$LITHE_VERSION"
		}

		kotlin {
			sourceSets {
				jsMain.dependencies {
					implementation("io.github.ayfri.lithe:runtime-compose:$LITHE_VERSION")
				}
			}
		}
		""".trimIndent(),
	),
	InstallMethod(
		"Gradle (Groovy)", "gradle-color", "build.gradle", "text",
		"""
		plugins {
			// Compiles the .lithe files of the project
			id 'io.github.ayfri.lithe' version '$LITHE_VERSION'
		}

		kotlin {
			sourceSets {
				jsMain.dependencies {
					implementation 'io.github.ayfri.lithe:runtime-compose:$LITHE_VERSION'
				}
			}
		}
		""".trimIndent(),
	),
	InstallMethod(
		"Kotlin toolchain", "kotlin-color", "module.yaml", "yaml",
		"""
		product:
		  type: kmp/lib
		  platforms: [jvm, js]

		dependencies:
		  - io.github.ayfri.lithe:runtime:$LITHE_VERSION
		""".trimIndent(),
	),
	InstallMethod("From the repo", "github", "Terminal", "shell", QUICK_START),
)
