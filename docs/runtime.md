# Runtime

The `runtime` module is what generated components call. It holds the node API, the JVM HTML writer used for static rendering and the Kotlin/JS DOM applier used for hydration.
It exposes the Compose runtime (`remember`, `mutableStateOf`, effects, ...), so a component module only depends on `runtime`.

## Node API

Generated code emits three composables and two attribute setters. They are `expect` declarations, each platform implements them over its own node type:
raw `org.w3c.dom.Node` instances in the browser and a small HTML tree on the JVM. There is no wrapper object per DOM node.

```kotlin
@Composable
fun Counter() {
	var count by remember { mutableIntStateOf(0) }
	StaticHtml("<h1>Hello from Lithe</h1>")
	Element("button", { attr("type", "button"); on("click") { count++ } }) {
		Text("Count: ")
		Text(count.toString())
	}
	if (count > 0) Element("p", { attr("class", if (count % 2 == 0) "even" else "odd") }) { Text("Clicked") }
}
```

- `Element(tag, attrs, content)` emits one element. `attrs` runs on every composition and must make the same `attr` and `on` calls in the same order, because each call is
  memoized by its position and only writes to the DOM when its value changes.
- `attr(name, value)` sets an attribute. `null` removes it and `""` renders a bare attribute (`<button disabled>`).
- `on(type, listener)` assigns the `on<type>` property of the element (`onclick`), so a new listener replaces the previous one with one property write.
  `addEventListener` would need a removal on every recomposition because lambdas get a new identity. The listener has no parameters yet: the event object, and the
  `value` and `checked` properties needed by two-way bindings, come with the binding implementation. Listeners are absent from the server output.
- `"even" on condition` is the string when the condition holds and `""` otherwise, for space-separated attribute values.
- `Text(value)` emits one text node.
- `StaticHtml(html)` emits a subtree that never changes. `html` holds exactly one top-level element, so one Compose node is always one DOM child. A static run of
  markup with several siblings becomes several `StaticHtml` calls and one `Text` per static text.

## Server rendering

`renderToString(content)` (JVM) composes `content` against an HTML tree and prints it. The output is exactly what the composition emits:

- Text escapes `&` and `<`, attribute values (always double-quoted) escape `&` and `"`. `appendEscaped` is public so that a compiler producing `StaticHtml` strings
  writes the same bytes.
- Void elements (`area`, `base`, `br`, `col`, `embed`, `hr`, `img`, `input`, `link`, `meta`, `source`, `track`, `wbr`) are written `<br>`, without slash or end tag.
- A carriage return is written `&#13;`, since the parser turns a literal `\r\n` into `\n` and the text would no longer match its node.
- `script` and `style` text is not escaped, so it can't contain its own end tag (`</script`, `</style`, any case): rendering fails with an `IllegalArgumentException`.
- `pre`, `textarea` and `listing` get one extra newline when their content starts with one, because the parser drops the first newline after the start tag.
- There is no whitespace, no comment and no hydration marker between nodes.

Composition is synchronous: `setContent` returns with the whole tree, state read during composition has its current value, no recomposer runs.
`LaunchedEffect` never runs on the server, since coroutines launched by effects are never dispatched. `SideEffect` and `DisposableEffect` do run.
Renders are independent, concurrent calls are safe.

## Hydration

`hydrate(root, content)` (JS) composes `content` against the children of `root`. A root without children is rendered from scratch, so the same call serves
both cases. It returns a `Hydration` handle and can be called for several roots. `Hydration.dispose()` removes the composed nodes and stops recomposition and
effects: it disposes the composition and cancels its recomposer.

The DOM applier walks the existing DOM in composition order. Compose runs the node factories of the initial composition in pre-order with the parent as the
applier's current node, then enters the node, composes its children and leaves it. This order is pinned by `CompositionOrderTest`. The applier keeps a cursor on
the next unclaimed child of the current parent:

- An element is adopted when the cursor is an element with the same tag. Non-element nodes in front of it (whitespace, comments) are removed. Otherwise the element is
  created and the cursor stays where it is.
- A text node is adopted when the cursor is a text node. The parser merges adjacent texts (`Count: ` and `0` are one node in the HTML), so a longer node that starts
  with the value is split with `Text.splitText`, the head is adopted and the remainder stays the cursor for the next text. When the content differs the node is adopted
  whole and rewritten. An empty `Text` creates an empty text node, since the server writes nothing for it.
- A static node is adopted when the cursor is an element whose tag matches the start of the HTML, after the non-element nodes in front of it are removed too. Otherwise the HTML is parsed through a `<template>`, which parses
  any context including table rows. The children of a static node are never walked or cleaned.
- When Compose leaves an element, the children from the cursor on are removed, and so are the leftovers of the root when `hydrate` returns. After that, one Compose node
  is one DOM child and recompositions create, move and remove nodes normally.

Mismatch policy: structure is always repaired, state-driven text and attributes are rewritten by their update blocks. Two things are not repaired: attributes present only in
the server HTML, and the content of a static chunk when another chunk with the same tag sits at the same position. Both mean that the server and the client composed
different pages.

### HTML that parses back to the same tree

Hydration relies on the browser parsing the server HTML into the tree that was composed. The compiler has to keep to markup where that holds:

- A `<table>` holds its rows through a `<tbody>`, the parser inserts one otherwise.
- A `<p>` is closed by a following block element, nested `<a>` and `<form>` elements are split by the parser.
- The children of `<noscript>` and `<template>` are `StaticHtml`, their content is not part of the DOM tree.
- Dynamic SVG isn't possible yet because elements need `createElementNS`. Static SVG works through `StaticHtml`.

## Scheduling

State writes are applied in a microtask: one global write observer schedules `Snapshot.sendApplyNotifications()` once, so the writes of one handler produce one
notification. Recomposition runs on `requestAnimationFrame`: it runs before paint, merges several input events into one frame, gives `withFrameNanos` real frame
times and sleeps in hidden tabs. Effects run on a three-line microtask dispatcher, which avoids the `postMessage` based `Dispatchers.Main` of kotlinx.coroutines.
Because the dispatcher runs every continuation as a microtask, an effect that loops on `yield()` without suspending on a frame or a timer (`while (true) { yield() }`)
never returns to the event loop and freezes the page.

## Browser target

Lithe targets Baseline early 2025 without polyfills. The runtime uses `queueMicrotask`, `requestAnimationFrame`, `<template>` and `Text.splitText`. Their status is on
[webstatus.dev](https://webstatus.dev).

The toolchain links `js/app` modules into ES modules with ES2015 classes, one `.mjs` file per Kotlin file, with an entry `hello.mjs`. The link step has no setting in
`module.yaml`: `settings.kotlin.freeCompilerArgs` only reaches the compile step, and the output is not minified. The link output is under
`build/artifacts/CompiledWebArtifact/<module>js<variant>/kotlin-output` and only the release variant links (`./kotlin build -m hello -v release`).

Loading that output as is isn't possible with the compiler 2.4.20, because 19 import lines inside the Compose runtime modules point to files named `...mjs` or `.mjs`
(for example `composer/gapbuffer/SlotTable.mjs` imports `./...mjs` for `composeRuntimeError`), and the browser stops at the first missing module. The exporting files exist
(`Composer.mjs`), only the path is wrong. Rewriting each broken import to the file that exports the symbol makes the page hydrate and run. The bug is in the per-file
output of the compiler, not in the toolchain: linking the same klibs per file through the compiler directly gives the same broken imports, and linking one file per
Kotlin module gives none. The [dev server](dev-server.md) links per module.

## Decisions

- **`expect`/`actual` over a node interface.** An interface would dispatch every call and keep every member alive in the bundle, and would need a wrapper object per DOM
  node. The common API is five declarations and each platform emits nodes with `ComposeNode`.
- **No hydration markers.** The server writes the HTML a person would write, the client matches it by walking the tree. Markers would add bytes to every page.
- **One element per static chunk.** It keeps one Compose node equal to one DOM child, so indexes passed to the applier are DOM indexes.
- **Property event handlers.** See `on` above. Listener modifiers (`once`, `passive`) will switch to `addEventListener` with an `AbortSignal`.
- **Compose HTML and Kobweb.** Lithe nodes are plain DOM nodes, so an adapter can mount one composition inside an element of the other.

## Bundle size

Measure what the browser loads: the modules reachable from the entry file, not the whole output directory. A PowerShell snippet to compress a file:

```powershell
$b = [IO.File]::ReadAllBytes($js); $ms = [IO.MemoryStream]::new()
$z = [IO.Compression.BrotliStream]::new($ms, [IO.Compression.CompressionLevel]::SmallestSize, $true); $z.Write($b, 0, $b.Length); $z.Dispose(); $ms.Length
```

Measured on the `hello` release link, modules reachable from `hello.mjs`:

| State | Files | Raw | gzip | Brotli |
|-------|------:|----:|-----:|-------:|
| Before the node API (one `escapeHtml` call) | 10 | 9,861 | 2,212 | 1,946 |
| With the Compose runtime, hydration and the counter, as emitted | 276 | 2,632,814 | 402,868 | 230,476 |
| Same files bundled and minified with esbuild (reference only) | 1 | 711,333 | 188,993 | 138,025 |

gzip and Brotli are computed on the concatenation of the files at the smallest size setting. Compressing each file separately gives 515,856 (gzip) and 448,706 (Brotli).
`components-resources`, Compose foundation and UI and Skiko are linked into the output but no module of that output is reachable from the entry, so none is loaded.
The Compose compiler plugin runs with `sourceInformation` enabled and the toolchain exposes no setting for it: the strings (`C(Counter)13@436L33,...`) are in the
generated modules, a few hundred bytes for the counter.
