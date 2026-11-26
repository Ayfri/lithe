# Architecture

## Pipeline

```
Counter.lithe ──(lithe compiler)──> Counter.kt (@Composable)
                                        │
                     ┌──────────────────┴──────────────────┐
                     ▼                                     ▼
              JVM, at build time                    Kotlin/JS, in the browser
         Compose runtime + HTML writer          Compose runtime + DOM applier
                     │                                     │
                     ▼                                     ▼
          static index.html + CSS  ───served───>  hydrates the existing DOM
```

1. The **compiler** reads `.lithe` files and generates plain Kotlin sources, one `@Composable` function per component.
2. At build time, the generated components run on the **JVM** against an HTML writer, which produces the static pages (SSG).
3. In the browser, the same components run on **Kotlin/JS** against a DOM applier, which adopts the pre-rendered DOM (hydration) instead of rebuilding it.

## Decisions

### Compose runtime, not Compose Multiplatform UI

Compose Multiplatform for web draws on a canvas through Skia and Wasm: the page has no real HTML, and the download is several megabytes. Lithe only uses the
**Compose runtime** (the compiler plugin, recomposition and state), with its own appliers that work on real DOM nodes. This is the same base as Compose HTML,
which Kobweb is built on.

### One component model, two appliers

The generated code targets a multiplatform node API from the `runtime` module, not the Compose HTML API directly, because Compose HTML is JS-only and renders
into an empty root, so it can neither render on the JVM nor hydrate existing HTML. The `runtime` module targets both JVM (HTML writer) and JS (DOM applier).
Kobweb and Compose HTML interop goes through an adapter on top of this API.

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
is rendered at build time only and never hydrated. There is no setting for it, the output is always the smallest one. This is the design: the
[compiler](compiler.md#limits) hydrates the whole app for now.

### Browser-only code

DOM event handlers, `mount`, `effect`, `@this` and element refs use browser types (`PointerEvent`, `window`, `HTMLCanvasElement`), which have no JVM
equivalent: the typed DOM wrappers of `kotlin-browser` are published for JS and Wasm only. The compiler therefore writes two outputs per component. The JS
output holds everything and uses the wrappers' types. The JVM output used for static rendering leaves those parts out, since they never run on the server,
along with every script statement that uses a browser API, which the compiler [finds on its own](compiler.md#browser-only-code) rather than asking for a
marker. Props and callbacks between components stay in both outputs.

The DOM types are the ones of `kotlin-browser`, because the DOM bindings of the standard library lack current APIs such as `ResizeObserver`,
`IntersectionObserver` and `AbortController`.

### A custom file format

Components live in `.lithe` files instead of `.kt` files, so the template syntax is not limited by Kotlin's grammar, and template-only changes can be reloaded
without recompiling Kotlin.

### Hot reload

Compose Hot Reload only works on the JVM desktop target, so Lithe needs its own mechanism for the browser. Template-only edits can be patched without a Kotlin
recompile; edits to Kotlin code inside a component still go through an incremental Kotlin/JS compilation. The [dev server](dev-server.md) runs that rebuild
and pushes reload events to the browser.
