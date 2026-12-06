<h1 align="center">Lithe</h1>
<p align="center">Single-file components for Kotlin: HTML first, fine-grained updates, no virtual DOM.</p>

<p align="center">
	<a href="https://github.com/Ayfri/lithe">
		<img src="https://img.shields.io/github/stars/Ayfri/lithe?color=darkcyan&logo=github&style=flat-square" title="Stars" alt="Stars">
	</a>
	<a href="LICENSE">
		<img src="https://img.shields.io/github/license/Ayfri/lithe?style=flat-square" alt="License">
	</a>
	<a href="https://central.sonatype.com/namespace/io.github.ayfri.lithe">
		<img src="https://img.shields.io/maven-central/v/io.github.ayfri.lithe/runtime?style=flat-square&logo=apachemaven&label=maven%20central" alt="Maven Central">
	</a>
	<img src="https://img.shields.io/badge/Kotlin-2.5-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin 2.5">
	<img src="https://img.shields.io/badge/Kotlin%2FJS-Baseline%202025-F7DF1E?style=flat-square&logo=javascript&logoColor=black" alt="Kotlin/JS, Baseline 2025">
	<img src="https://img.shields.io/badge/status-experimental-orange?style=flat-square" alt="Experimental">
</p>
<hr>

A component is a `.lithe` file that mixes Kotlin, HTML and scoped CSS, in the spirit of Svelte. It compiles to plain Kotlin on a small reactive runtime:
the page is rendered to HTML at build time, then hydrated in the browser by Kotlin/JS.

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

## Why Lithe

- **HTML first.** Every page is complete before any JavaScript runs. A page where nothing can change ships none, and a page where only some components can
  hydrates those alone, as islands.
- **Fine-grained updates.** A component runs once, and each dynamic part of the page follows the state it reads. There is no virtual DOM.
- **Plain Kotlin.** Props, state and handlers are Kotlin, with the typed DOM of `kotlin-browser`, and a client only carries what its components use.
- **Small.** The `todo` example is 14.4 KB of JavaScript with Brotli, 20.7 KB for the same page in Svelte 5.60.
- **Compose interop.** Components and Compose HTML composables mount each other, and only the sites that use Compose ship it.

## Features

| Area            | What you get                                                                                                                                  |
|-----------------|-----------------------------------------------------------------------------------------------------------------------------------------------|
| Template        | `@if`, `@for` with keys, `@when`, `@await`, `@key`, local `@fun` fragments, `<head>` elements and scoped styles that take Kotlin values.      |
| State           | `state`, `derived`, `effect`, and page values such as `window.innerWidth()` as delegates.                                                       |
| Bindings        | Two-way bindings of inputs, selects, radio and checkbox groups and `<details>`.                                                                |
| Routing         | `var path by window.route()`, `matchRoute("/blog/:slug", path)`, and links that move without reloading through the Navigation API.            |
| Ktor            | `call.respondLithe { Post(post = { post }) }` renders a page on each request, and the browser hydrates its islands only.                     |
| Kobweb          | A `.lithe` file under `pages` is a page, a component is a composable that Markdown pages render, and `apiData` reads an API route of the site. |
| Gradle          | A plugin that compiles `.lithe` files in a Compose project, or for a server and its client in a project with a `jvm` target.                 |
| Tooling         | A dev server that rebuilds on save, a language server, a VS Code extension and an IntelliJ IDEA plugin.                                      |

Browser target: [Baseline](https://web.dev/baseline) early 2025, with no polyfills.

## Install

The artifacts are `io.github.ayfri.lithe:runtime`, `runtime-compose`, `kobweb` and `compiler`, and the Gradle plugin `gradle-plugin`, all on
Maven Central from version 0.1.0. `ktor`, `workspace` and the server mode of the plugin come with the next release, and `./kotlin publish mavenLocal` puts
them in the local Maven repository until then. A Gradle project resolves their JVM and JavaScript variants:

```kotlin
// settings.gradle.kts
pluginManagement {
	repositories {
		mavenCentral()
		gradlePluginPortal()
	}
	resolutionStrategy {
		eachPlugin {
			if (requested.id.id == "io.github.ayfri.lithe") useModule("io.github.ayfri.lithe:gradle-plugin:${requested.version}")
		}
	}
}
```

```kotlin
// build.gradle.kts of a Kobweb or Compose HTML module
plugins {
	id("io.github.ayfri.lithe") version "0.1.0"
}

kotlin {
	sourceSets {
		jsMain.dependencies {
			implementation("io.github.ayfri.lithe:kobweb:0.1.0")
			implementation("io.github.ayfri.lithe:runtime-compose:0.1.0")
		}
	}
}
```

[`examples/kobweb`](examples/kobweb) is a complete Kobweb site with its build files, and [`examples/ktor`](examples/ktor) a Ktor server that renders
its pages on each request. The plugin has no marker artifact yet, which is why `settings.gradle.kts` maps its id to its module.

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
| JavaScript, Brotli         | 14.4 KB  | 20.7 KB  |
| Hydration, desktop CPU     | 7.5 ms   | 7.8 ms   |
| Hydration, CPU slowed 4x   | 42.9 ms  | 43.7 ms  |

On a table, Svelte is ahead for creating 1,000 rows (6.7 ms against 9.7 ms) and hydrating them (10.1 ms against 18.0 ms), and Lithe for selecting one row
among 10,000 (1.9 ms against 4.4 ms). The figures are with Svelte 5.60.0, the size of Lithe of 2026-12-06, the one of Svelte of 2026-12-03 and the times of 2026-12-04.
[Performance](examples/website/site/src/jsMain/resources/markdown/docs/reference/performance.md) has the method, the ranges and every other figure.

## Documentation

The documentation is part of the Lithe website, `examples/website`, a Kobweb site written with Lithe. Its pages are the Markdown files of
[`examples/website/site/src/jsMain/resources/markdown/docs`](examples/website/site/src/jsMain/resources/markdown/docs):

| Page                                                                                                                      | Content                                                         |
|---------------------------------------------------------------------------------------------------------------------------|-----------------------------------------------------------------|
| [Getting started](examples/website/site/src/jsMain/resources/markdown/docs/gettingStarted.md)                             | Running an example, then an app of your own.                    |
| [How it works](examples/website/site/src/jsMain/resources/markdown/docs/howItWorks.md)                                    | How a `.lithe` file becomes HTML and JavaScript.                |
| [Components](examples/website/site/src/jsMain/resources/markdown/docs/components/files.md)                                | How to write a component, in ten pages.                         |
| [Static sites](examples/website/site/src/jsMain/resources/markdown/docs/sites/staticSites.md)                             | Site builds, islands, hydration, routing, the dev server, Compose, Kobweb and Ktor. |
| [Editors](examples/website/site/src/jsMain/resources/markdown/docs/tooling/editors.md)                                    | The language server, VS Code and IntelliJ IDEA.                 |
| [Compile errors and warnings](examples/website/site/src/jsMain/resources/markdown/docs/reference/errors.md)               | Every error and warning of the compiler, with its cause.        |
| [Build, dev server and runtime errors](examples/website/site/src/jsMain/resources/markdown/docs/reference/buildErrors.md) | The messages of a site build, the dev server and a running app. |
| [Generated code](examples/website/site/src/jsMain/resources/markdown/docs/reference/generatedCode.md)                     | What the compiler writes.                                       |
| [Runtime API](examples/website/site/src/jsMain/resources/markdown/docs/reference/runtimeApi.md)                           | The functions of the runtime, for Kotlin written by hand.       |
| [Performance](examples/website/site/src/jsMain/resources/markdown/docs/reference/performance.md)                          | Sizes and times.                                                |

## Repository

| Module                                                  | Role                                                            |
|---------------------------------------------------------|-----------------------------------------------------------------|
| `runtime`, `runtime-compose`, `kobweb`, `ktor`          | The libraries an app depends on.                                |
| `compiler`, `workspace`, `builder`, `cli`, `devserver`  | What a `.lithe` file becomes, and the site builds and dev server. |
| `gradle-plugin`                                         | Compiles `.lithe` files in a Gradle Compose project or for a server. |
| `lsp`, `editors/vscode`                                 | The language server and the VS Code extension.                  |
| `examples`, `benchmarks`, `e2e`                         | The apps, the measurements and the end to end tests.            |

## Contributing

Lithe is experimental, and its syntax is designed step by step: open an issue before a pull request that changes it. `./kotlin test` must pass, and a
change that can move the bundle size comes with the new measure.

## License

This project is licensed under the Apache License 2.0, see the [LICENSE](LICENSE) file for details.
