# Introduction

Lithe is a web UI library for Kotlin. A component is a `.lithe` file that mixes Kotlin, HTML and scoped CSS, in the spirit of single-file components. It
compiles to plain Kotlin on a small reactive runtime: the page is rendered to HTML at build time, then hydrated in the browser by Kotlin/JS.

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

This is that component, running in the page:

{{{ .demos.Counter }}}

> Lithe is experimental. Nothing is published to a package repository, so an app is a module of the [Lithe repository](https://github.com/Ayfri/lithe),
> or a Gradle project that takes Lithe from the local Maven repository, like a [Kobweb](/docs/sites/kobweb) site.

## What it does

- **HTML first.** Every page is complete before any JavaScript runs. A page where nothing can change ships none, and a page where only some components can
  hydrates those alone, as [islands](/docs/sites/islands).
- **Fine-grained updates.** A component runs once, and each dynamic part of the page follows the [state](/docs/components/state) it reads. There is no
  virtual DOM.
- **Plain Kotlin.** Props, state and handlers are Kotlin, with the typed DOM of `kotlin-browser`, and a client only carries what its components use.
- **A template language.** [`@if`, `@for` with keys, `@when`](/docs/components/control-flow), [`@await`](/docs/components/async), `@key`, local `@fun`
  fragments, [two-way bindings](/docs/components/bindings) of inputs, selects, radio and checkbox groups and `<details>`, [`<head>`](/docs/components/head)
  elements and [scoped styles](/docs/components/styles) that take Kotlin values.
- **Routing.** `var path by window.route()` follows the URL, `matchRoute("/blog/:slug", path)` picks the content, and links move without reloading through
  the Navigation API where the browser has it. See [Routing](/docs/sites/routing).
- **Compose interop.** Components and Compose HTML composables [mount each other](/docs/sites/compose), and only the sites that use Compose ship it. A
  Gradle plugin compiles `.lithe` files in a Compose project, and in a [Kobweb](/docs/sites/kobweb) site a `.lithe` file under `pages` is a page.
- **Tooling.** A [dev server](/docs/sites/dev-server) that rebuilds on save and reloads an edit of the markup texts without a Kotlin compile, and a
  [language server](/docs/tooling/editors) with a VS Code extension and a setup for IntelliJ IDEA.

The browser target is [Baseline](https://web.dev/baseline) early 2025.

## Where to go next

| Page | What it covers |
|------|----------------|
| [Getting started](/docs/getting-started) | Running an example, then an app of your own. |
| [How it works](/docs/how-it-works) | From a `.lithe` file to HTML and JavaScript, and why it is built this way. |
| [Component files](/docs/components/files) | The script, props and the parts of a file. |
| [Static sites](/docs/sites/static-sites) | Building a site and what the build writes. |
| [Errors and warnings](/docs/reference/errors) | Every message, with its cause. |
| [Performance](/docs/reference/performance) | Sizes and times, against Svelte and Compose. |
