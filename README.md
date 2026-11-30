# Lithe

A web UI library for Kotlin. A component is a `.lithe` file that mixes Kotlin, HTML and scoped CSS, in the spirit of single-file components. It compiles to
plain Kotlin on a small reactive runtime: the page is rendered to HTML at build time, then hydrated in the browser by Kotlin/JS.

```html
<script kotlin>
	prop val step: Int = 1

	var count by state(0)
	val doubled by derived { count * 2 }
</script>

<button class="counter" @click={count += step}>{count} × 2 = {doubled}</button>

@if (count > 10) {
	<p>That's a lot of clicks.</p>
}

<style>
	.counter { padding: .5rem 1rem; }
</style>
```

Lithe is experimental. Nothing is published to a package repository, so an app is a module of this repository.

## What it does

- **HTML first.** Every page is complete before any JavaScript runs. A page where nothing can change ships none, and a page where only some components can
  hydrates those alone, as islands.
- **Fine-grained updates.** A component runs once, and each dynamic part of the page follows the state it reads. There is no virtual DOM.
- **Plain Kotlin.** Props, state and handlers are Kotlin, with the typed DOM of `kotlin-browser`, and a client only carries what its components use.
- **A template language.** `@if`, `@for` with keys, `@when`, `@await`, `@key`, local `@fun` fragments, two-way bindings of inputs, selects, radio and
  checkbox groups and `<details>`, `<head>` elements and scoped styles that take Kotlin values.
- **Routing.** `var path by window.route()` follows the URL, `matchRoute("/blog/:slug", path)` picks the content, and links move without reloading through the
  Navigation API where the browser has it. A router package plugs in as a route source.
- **Compose interop.** Components and Compose HTML composables mount each other, and only the sites that use Compose ship it. A Gradle plugin compiles
  `.lithe` files in a Compose project. In a Kobweb site, a `.lithe` file under `pages` is a page, with the route of its file name and options in
  `<page />`, a component is a composable that Markdown pages render, and `apiData` reads an API route of the site.
- **Tooling.** A dev server that rebuilds on save, and reloads an edit of the markup texts without a Kotlin compile, plus a language server with a VS Code
  extension and a setup for IntelliJ IDEA.

Browser target: [Baseline](https://web.dev/baseline) early 2025.

## Quick start

The [Kotlin toolchain](https://github.com/JetBrains/amper) wrappers are committed and provide the JDK, so a shell is all it takes. On Windows, use
`.\kotlin.bat` instead of `./kotlin`.

```shell
git clone https://github.com/Ayfri/lithe.git
cd lithe

# Build the example once, which fetches its libraries
./kotlin build -m todo

# Serve it on http://127.0.0.1:8080 and rebuild on every save
./kotlin run -m devserver -- --module examples/todo

# Or write the production site to build/lithe/todo/dist
./kotlin run -m cli -- examples/todo
```

`examples/tasks` is a complete app, and `examples/features/` has one small app per feature. `./kotlin test` runs every test, the end to end ones in a
headless Chrome when one is installed.

## How it compares

The `todo` example against the same page written with Svelte, both pre-rendered and hydrated:

| `todo` page                | Lithe    | Svelte   |
|----------------------------|---------:|---------:|
| JavaScript, Brotli         | 16.9 KB  | 22.0 KB  |
| Hydration, desktop CPU     | 8.6 ms   | 9.2 ms   |
| Hydration, CPU slowed 4x   | 48.7 ms  | 47.5 ms  |

On a table, Svelte is ahead for creating 1,000 rows (6.4 ms against 9.8 ms) and hydrating them (9.8 ms against 16.3 ms), and Lithe for selecting one row
among 10,000 (1.9 ms against 4.1 ms). [Performance](examples/website/site/src/jsMain/resources/markdown/docs/reference/performance.md) has the method, the
ranges and every other figure.

## Documentation

The documentation is part of the Lithe website, `examples/website`, a Kobweb site written with Lithe. Its pages are the Markdown files of
[`examples/website/site/src/jsMain/resources/markdown/docs`](examples/website/site/src/jsMain/resources/markdown/docs):

| Page                                                                                                            | Content                                                |
|-----------------------------------------------------------------------------------------------------------------|--------------------------------------------------------|
| [Getting started](examples/website/site/src/jsMain/resources/markdown/docs/gettingStarted.md)                   | Running an example, then an app of your own.           |
| [How it works](examples/website/site/src/jsMain/resources/markdown/docs/howItWorks.md)                          | How a `.lithe` file becomes HTML and JavaScript.       |
| [Components](examples/website/site/src/jsMain/resources/markdown/docs/components/files.md)                      | How to write a component, in ten pages.                |
| [Static sites](examples/website/site/src/jsMain/resources/markdown/docs/sites/staticSites.md)                   | Site builds, islands, hydration, routing, the dev server, Compose and Kobweb. |
| [Editors](examples/website/site/src/jsMain/resources/markdown/docs/tooling/editors.md)                          | The language server, VS Code and IntelliJ IDEA.        |
| [Compile errors and warnings](examples/website/site/src/jsMain/resources/markdown/docs/reference/errors.md)     | Every error and warning of the compiler, with its cause. |
| [Build, dev server and runtime errors](examples/website/site/src/jsMain/resources/markdown/docs/reference/buildErrors.md) | The messages of a site build, the dev server and a running app. |
| [Generated code](examples/website/site/src/jsMain/resources/markdown/docs/reference/generatedCode.md)           | What the compiler writes.                              |
| [Runtime API](examples/website/site/src/jsMain/resources/markdown/docs/reference/runtimeApi.md)                 | The functions of the runtime, for Kotlin written by hand. |
| [Performance](examples/website/site/src/jsMain/resources/markdown/docs/reference/performance.md)                | Sizes and times.                                       |

## License

This project is licensed under the Apache License 2.0, see the [LICENSE](LICENSE) file for details.
