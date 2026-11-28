# Architecture

## Pipeline

```
Counter.lithe ──(lithe compiler)──> Counter.kt for the JVM + Counter.kt for the browser
                                        │
                     ┌──────────────────┴──────────────────┐
                     ▼                                     ▼
              JVM, at build time                    Kotlin/JS, in the browser
           runtime + HTML writer                    runtime + DOM code
                     │                                     │
                     ▼                                     ▼
          static index.html + CSS  ───served───>  hydrates the existing DOM
```

1. The **compiler** reads `.lithe` files and generates plain Kotlin sources, one function per component.
2. At build time, the generated components run on the **JVM** against an HTML writer, which produces the static pages (SSG).
3. In the browser, the same components run on **Kotlin/JS** against the DOM, adopting the pre-rendered nodes (hydration) instead of rebuilding them.

## Decisions

### Own fine-grained runtime

Components run on Lithe's own [runtime](runtime.md): reactive signals in the style of Svelte and Solid, where a component runs once and each dynamic part
of the page updates on its own. Components don't run on the Compose runtime, which recomposes whole functions and needs its machinery on the client: on
`examples/todo`, that client is several times larger and hydrates about 4 times slower ([measurements](benchmarks.md#page-load)). Compose Multiplatform UI
isn't an option either, because it draws on a canvas through Skia and Wasm: the page has no real HTML, and the download is several megabytes.

Lithe stays compatible with Compose: its builds compile modules that use Compose, and since the output is plain DOM, a component and a Compose HTML
composable can [mount each other](runtime.md#compose). Only the sites that use Compose ship it.

### One component model, two platforms

The `runtime` module targets both the JVM (HTML writer) and JS (DOM), behind one node API. Compose HTML is JS-only and renders into an empty root, so it
can neither render on the JVM nor hydrate existing HTML.

### SSG with hydration

Pages are rendered to HTML at build time, so the served page is complete before any JavaScript runs. The client bundle only takes over the interactive parts.
Kobweb's own static export runs the app in a headless browser; Lithe renders on the JVM directly, which needs no browser.

### Kotlin/JS, not Wasm

Kotlin/JS gives the smallest bundle and direct DOM access. Wasm needs a bigger initial download and goes through interop for every DOM call, which goes
against the light runtime goal.

### Browser target: Baseline early 2025

Lithe targets browsers that support every web feature that reached [Baseline](https://web.dev/baseline) by early 2025. The runtime ships no polyfill
and no legacy fallback, the generated JS and CSS use modern syntax and APIs directly (ES modules, CSS nesting, `:has()`, container queries, `@layer`), and the
HTML uses modern loading primitives (`type="module"`, `modulepreload`, `fetchpriority`). A feature that became Baseline later is used only when the page
stays correct without it.

### Performance and SEO by default

Every page is complete, semantic HTML before any JavaScript runs, so crawlers and users get the full content on the first response. Static parts of a page
ship no JavaScript at all, and the output HTML, CSS and JS contain nothing that the page does not use.

The compiler decides on its own which parts of a page are interactive: a component with no state, no event and no effect, whose children are static too,
is rendered at build time only and never hydrated. There is no setting for it, the output is always the smallest one. This is the design: it applies to
whole pages for now, a page where nothing can change [ships no JavaScript](development.md#static-pages) and any other one
[hydrates the whole app](compiler.md#limits).

### Browser-only code

DOM event handlers, `mount`, `effect`, `@mount` and element refs use browser types (`PointerEvent`, `window`, `HTMLCanvasElement`), which have no JVM
equivalent: the typed DOM wrappers of `kotlin-browser` are published for JS and Wasm only. The compiler therefore writes two outputs per component. The JS
output holds everything and uses the wrappers' types. The JVM output used for static rendering leaves those parts out, since they never run on the server,
along with every script statement that uses a browser API, which the compiler [finds on its own](compiler.md#browser-only-code) rather than asking for a
marker. Props and callbacks between components stay in both outputs.

The DOM types are the ones of `kotlin-browser`, because the DOM bindings of the standard library lack current APIs such as `ResizeObserver`,
`IntersectionObserver` and `AbortController`.

### A custom file format

Components live in `.lithe` files instead of `.kt` files, so the template syntax is not limited by Kotlin's grammar, and the markup can be read apart from
the Kotlin around it.

### Hot reload

Compose Hot Reload only works on the JVM desktop target, so Lithe needs its own mechanism for the browser. The [dev server](dev-server.md) rebuilds a changed
component through an incremental Kotlin/JS compilation and pushes reload events to the browser. An edit of the texts and attribute values of the markup
alone compiles nothing, because the Kotlin of a development build [reads them at runtime](dev-server.md#build). Patching such an edit into the running page,
which would keep its state, isn't possible yet: the page reloads.
