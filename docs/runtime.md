# Runtime

The `runtime` module is what generated components call: reactive state, the node API, bindings and effects, the JVM HTML writer used for static rendering
and the Kotlin/JS DOM code used for hydration. Its only dependency is, on JS, [`kotlin-browser`](https://github.com/JetBrains/kotlin-wrappers), whose DOM
types components use, so a component module only depends on `runtime`.

## Reactivity

A component function runs once. What can change is a lambda, which the browser runs again when the state it read changes.

- `state(initial)` is a reactive variable, used as `var count by state(0)`. Writing a value equal to the current one does nothing.
- `derived { }` is a value computed from state, `val doubled by derived { count * 2 }`. It computes when something reads it and one of its sources changed,
  and its readers only run again when the result differs. A computation that throws throws to whatever reads the value, and runs again once one of its
  sources changes. A write replaces the value until the next change of a source. A value whose scope left lets go of its sources while nothing reads it:
  a written one then holds while the computation gives what it gave at the write, and the same goes for static rendering.
- `ref<T>()` holds an element reference.
- `prop(accessor, default)` and `bindable(accessor, onChange)` are the locals of props. A prop is a `() -> T` accessor, so a component follows what its
  parent passes. A bound `prop var` writes through the callback and reads the parent's value back. Without a binding a write stays local until the value
  the parent passes changes. Static rendering passes the default as a `lazy`, `prop(accessor, lazy { default })`, because a derived value computes at each
  read there.
- `mount { }` (JS) runs a block once the component is in the page. `effect { }` (JS) runs it after the first render and again whenever something it read
  changes.
- `keySelector { }` tells whether a key is the value its block gives, and a change only runs the readers of the old and the new key. The compiler writes
  it for the [rows of a `@for`](compiler.md#generated-code) that compare their key with a value.
- `untracked { }` runs a block without following what it reads, so a change of those values doesn't run the effect again.
- `onDispose { }` registers a cleanup: it runs when the component, the `mount` block or the element of a `@mount` block leaves the page, and in an
  `effect` also before the next run. Called outside of all of them, it throws.

Effects, derived values and cleanups belong to the scope that created them: the component tree, a branch of an `@if`, the content of a `@key`, or an item
of a `@for`. Leaving the page disposes the scope, which stops its effects and runs its cleanups. A derived value that something outside of the scope still
reads goes on following its sources, which is what a top-level `derived` needs: the first component that reads it creates it.

A disposed scope owns nothing more: what a block creates after disposing its own scope is disposed at once, and what it reads leaves no subscription. A
derived value read after its scope left, by a late callback for instance, computes without staying subscribed to its sources.

State writes are applied in a microtask, so the writes of one handler update the DOM once, before the next paint. Effects run in the order they were
created, so a block runs before what it contains: a branch that disappears is removed before its content reads state that no longer holds. `mount` and
`effect` blocks run after the DOM updates of the same pass. A block that throws doesn't stop the others, the first failure is thrown at the end of the
pass. That also holds for what a pass builds: a text, an attribute, a branch or a list that throws the first time it runs keeps its place in the page, what
follows it is built, and it runs again when the state it read changes. An effect that keeps writing the state it reads fails after 1000 rounds: the pass stops running effects, those
still waiting run again at their next change, and the failure is thrown at the end of the pass. The same goes for cleanups: every cleanup of a scope that
leaves runs, and the first failure is thrown once they all ran, at the end of the pass when one is running.

State shared between components is a `state` or a `derived` declared in a Kotlin file, at the top level, in an `object` or in a class. The JVM renders
pages on the same declarations, so a shared state written during static rendering is visible to the other renders of the process.

## Node API

Components receive the `Ui` they render into as a context parameter and call functions that build nodes in document order. This is what a component written
by hand looks like (`examples/hello`):

```kotlin
context(_: Ui)
fun Counter() {
	var count by state(0)
	StaticHtml("<h1>Hello from Lithe</h1>")
	Element("button", { attr("type", "button"); on("click") { count++ } }) {
		Text("Count: ")
		Text { count.toString() }
	}
	Choose({ if (count > 0) 0 else -1 }) {
		Element("p", { attr("class") { if (count % 2 == 0) "even" else "odd" } }) { Text("Clicked") }
	}
}
```

- `Element(tag, attrs, content)` builds one element.
- `tagName(name)` gives back the name of an element that comes from a value, and fails for one that could start more markup. That includes the
  elements whose content the browser reads as text: `script`, `style`, `textarea`, `title`, `xmp`, `iframe`, `noembed`, `noframes`, `noscript` and
  `plaintext`. A custom element name like `my-card` is one.
- `RawElement(tag, attrs, html)` builds an element whose content is `html`, unescaped, for `@html` and for `<script>` and `<style>` with dynamic
  attributes.
- `Text(value)` builds a text node that never changes, `Text { value }` one that follows the state it reads. `Comment(text)` builds a comment.
- `StaticHtml(html)` builds a subtree that never changes. `html` holds exactly one top-level element. A static run of markup with several siblings is
  several `StaticHtml` calls and one `Text` per static text.
- `ClonedElement(html) { }` (JS) builds one element by cloning its HTML, parsed once, which holds the tags and what never changes. The lambda gives the
  rest: `bindings { }` the attributes and listeners of an element, `childAt(index) { }` goes into a child element and `textAt(index) { value }` writes a
  text node, children counted as the HTML holds them. The compiler writes the [rows of a `@for`](compiler.md#generated-code) this way.
- `Choose(branch, content)` builds the content of the branch `branch` returns, nothing for a negative one, and rebuilds when the number changes.
- `Key(value, content)` builds `content` again from scratch each time `value` returns something that doesn't equal the last one. Static rendering builds it
  once without reading `value`. It can't be used inside `Head`.
- `Each(items, key, content)` builds `content` once per item, which it reads through an accessor. With a `key`, reordering moves the nodes of as few items
  as possible (swapping two moves two), and a new value for the same key updates the item in place. Without a key an item is identified by its position. Two
  items with the same key are an error, which leaves the list as it was: a list that gets them as its first items is empty, at its place, until the keys
  are unique. An item that fails is left out: the list holds the other items, and builds it again at its next change.
- `loopItems(x)` gives the list `Each` takes from what a `for` loop accepts: an `Iterable`, a `Map`, an array, a `Sequence` or a `CharSequence`.
- `Try(content, catch)` builds `content`, and `catch(error, retry)` in its place when building it or one of its effects throws, see
  [error boundaries](syntax.md#error-boundaries). In the browser it is built between two anchors like a branch, and an effect of the content that fails
  gives its error to the closest `Try` above it through the scope that owns it, which is how a text that throws on an update reaches it. Static rendering
  takes back what the content wrote before it threw. It can't be used inside `Head`.
- `Await(load, pending, catch, content)` builds `content` with the value the suspend lambda `load` returns, which it reads through an accessor, `pending`
  while it loads and `catch` when it throws, see [Await](#await). It can't be used inside `Head`.
- `Head(content)` builds elements of the document `<head>`, see [Head](#head).
- `devLiterals(component)` gives the texts of the markup of a component in a [development build](dev-server.md#build), from the tables `loadDevLiterals`
  reads before it renders. A production build calls neither.

`@Markup` marks the type of a prop that receives markup. The compiler gives each of its parameters as an accessor.

## Attributes and listeners

- `attr(name, value)` sets an attribute that never changes. The server HTML has it, so the browser only writes it on an element it creates. `null` leaves it
  out and `""` renders it bare (`<button disabled>`).
- `attr(name) { value }` sets an attribute that follows the state it reads, and writes it when the value changes. On `<input>`, `value` and `checked` also
  write the property, which is what the control shows once the user touched it, and so does `selected` on `<option>`.
- `attrValue(name) { value }` takes any value: `null` and `false` remove the attribute, `true` makes it bare, anything else is its `textOf`.
- `attributes { map }` writes every attribute of an element that spreads a map, and removes the names that left it.
- `Attributes<E>` is what a [rest prop](syntax.md#rest-prop) holds: a `Map<String, String?>` that computes each value when read, and `listen(element)`,
  which adds the listeners the parent gave.
- `textOf(value)` renders `null` as nothing and prints numbers like JavaScript on both platforms (`30.0` is `30`), so the server and the browser agree.
  `spaced` builds the value of a list (`null` and blank entries dropped, single spaces), `styleEntry` and `joinStyles` build `style` values.
- `"even" on condition` is the string when the condition holds and `""` otherwise, for the entries of a list.
- `on(type, listener)` assigns the `on<type>` property of the element (`onclick`). `onEvent<E>(type) { event -> }` (JS) passes the event.
  `addListener<E>(type) { event -> }` (JS) is for the events that have no such property, custom ones and `focusout` for instance. Listeners are absent
  from the server output.
- `target.addListener<E>(type) { event -> }` (JS) listens on any `EventTarget`, like the window, until what called it leaves the page.
- `io.github.ayfri.lithe.dom` (JS) holds one function per typed event of the window, the document and elements (`window.onkeydown { }`), which calls
  `addListener`. `EventListenersTest` of the builder generates them from the sources of the Kotlin browser wrappers. A build only ships the ones it calls.
- The same package holds the [values of the page](syntax.md#window-document-and-body), such as `window.innerWidth()` and `window.scrollY()`. Each returns a
  state that takes the real value once the component is in the page and after each change. Writing a scroll one scrolls the page, except on its first run,
  because the browser restores the position on reload.
- `bindValue({ value }) { }` and `bindChecked({ checked }) { }` (JS) bind a control both ways: the property follows the state, the `input` or `change` event
  writes it back. What the user typed or checked in a server rendered control before the page hydrated is written to the state instead of being replaced.
- `thisRef { }` (JS) sets a reference when the element is built, before any `mount` of the same pass runs, and clears it when the element leaves.
  `setup { element -> }` runs once the element is in the page, and its `onDispose` blocks run when the element leaves.

## Server rendering

`renderPage(content)` (JVM) runs `content` and writes the HTML as it goes. It returns the `body`, the `head` (the elements of the `Head` blocks, one per
line) and `removeReplaced(template)`, which takes out of a page template the head elements that `head` sets too. `renderToString(content)` is the body
alone.

- Text escapes `&` and `<`, attribute values (always double-quoted) escape `&` and `"`. `appendEscaped` is public so that a compiler producing `StaticHtml`
  strings writes the same bytes.
- Void elements (`area`, `base`, `br`, `col`, `embed`, `hr`, `img`, `input`, `link`, `meta`, `source`, `track`, `wbr`) are written `<br>`, without slash or
  end tag.
- A carriage return is written `&#13;`, since the parser turns a literal `\r\n` into `\n` and the text would no longer match its node.
- `script` and `style` text is not escaped, so it can't contain its own end tag (`</script`, `</style`, any case): rendering fails with an
  `IllegalArgumentException`.
- An attribute name, which a spread map can take from data, can't be empty or hold whitespace, a control character, `"`, `'`, `<`, `>`, `/` or `=`:
  rendering fails with an `IllegalArgumentException`, since the name would start more markup.
- `pre`, `textarea` and `listing` get one extra newline when their content starts with one, because the parser drops the first newline after the start tag.
- There is no whitespace between nodes, and the only hydration markers are the comments `<!--[-->` and `<!--]-->` around the content of an `Await`.

Every value is computed once with the state it reads at that moment, and nothing subscribes to anything: no effect, `mount` or listener runs. Concurrent
renders are independent.

## Hydration

`hydrate(root, content)` (JS) runs `content` against the children of `root`. A root without children is rendered from scratch, so the same call serves both
cases. It returns once the `mount` and `effect` blocks ran, with a `Hydration` handle, and can be called for several roots. `Hydration.dispose()` stops the
effects, runs the cleanups and removes the nodes, then throws the first failure of a cleanup.

A text, an attribute or a block that throws while the page is hydrated doesn't stop it: the text is empty, the attribute is the one the server wrote, the
block holds what it built so far, each at its place, and the rest of the page is hydrated, listeners included. `hydrate` throws the first failure once the
page is up, and what failed runs again when the state it read changes. Code that throws outside of those, like the script of a component, stops the
hydration where it is.

The DOM code walks the existing DOM in document order with a cursor on the next unclaimed child of the current parent:

- An element is adopted when the cursor is an element with the same tag. Non-element nodes in front of it (whitespace, comments) are removed. Otherwise the
  element is created and the cursor stays where it is.
- A text node is adopted when the cursor is a text node. The parser merges adjacent texts (`Count: ` and `0` are one node in the HTML), so a longer node
  that starts with the value is split with `Text.splitText`, the head is adopted and the remainder stays the cursor for the next text. When the content
  differs the node is adopted whole and rewritten. An empty `Text` creates an empty text node, since the server writes nothing for it.
- A comment is adopted when the cursor is a comment.
- A static node is adopted when the cursor is an element whose tag matches the start of the HTML, after the non-element nodes in front of it are removed too.
  Otherwise it is cloned from the HTML parsed through a `<template>`, which parses any context including table rows, once per distinct chunk: the HTML of a
  `StaticHtml` is meant to be a constant. The children of a static node are never walked or cleaned, and neither are those of a `RawElement`, which only
  writes its content when it was not adopted or when the value changes.
- A cloned element is adopted by its tag, and its content is brought to the shape of its HTML before it is bound: texts are written or added, and what the
  HTML doesn't have is removed. When an element of the HTML is missing, a clone takes the place of the whole element.
- The children nothing claimed are removed when the cursor leaves an element, and those of the root before any effect runs, so the nodes a `mount` block
  adds stay.

A branch, a list and the content of an `Await` are delimited by empty text nodes, which the browser adds while hydrating. Nodes created after hydration
are inserted before those anchors. An item of a list has no node of its own: it is the range from its first to its last node, which stay the same since
what can change inside it sits between anchors. An item that builds no node gets an empty text node. Code that replaces the first or last element of an
item, like a library that swaps an element for an icon, breaks the list.

A list that changes keeps the items at both ends that didn't move, then moves only those outside a longest sequence still in order. Emptying a list that is
the only content of its element removes every node in one write.

Mismatch policy: structure is always repaired, state-driven text and attributes are rewritten. Two things are not repaired: attributes present only in the
server HTML, and the content of a static chunk when another chunk with the same tag sits at the same position. Both mean that the server and the client
rendered different pages. Since an element is adopted by its tag, a list that is shorter in the server HTML lets a row take the following element of the
same tag, which then keeps the attributes the server gave it.

### HTML that parses back to the same tree

Hydration relies on the browser parsing the server HTML into the tree that was rendered. The compiler has to keep to markup where that holds:

- A `<table>` holds its rows through a `<tbody>`, the parser inserts one otherwise.
- A `<p>` is closed by a following block element, nested `<a>` and `<form>` elements are split by the parser.
- The children of `<noscript>` and `<template>` are `StaticHtml`, their content is not part of the DOM tree.
- The parser moves HTML elements like `<div>` or `<p>` out of `<svg>` and `<math>`, except in the [elements that hold HTML](#svg-and-mathml).

### SVG and MathML

The browser only draws an element of SVG or MathML that is in their namespace, so an element is created in the one of the place it goes to: `<svg>` and
`<math>` start theirs and their descendants stay in it. The content of `<foreignObject>`, `<desc>` and `<title>` in SVG, and of `<mi>`, `<mn>`, `<mo>`,
`<ms>` and `<mtext>` in MathML, is HTML again. A component needs no knowledge of where it is rendered. A static chunk is parsed inside an `<svg>` or
`<math>` when it goes into one.

## Islands

A page whose `App` needs no browser, but that renders components that do, hydrates those only, see [Static pages and
islands](development.md#static-pages-and-islands) for what the build decides. The runtime has two halves:

- `renderPage(islands) { }` (JVM) takes the components to mark, by qualified name, each with a function that writes its props. The content of such a
  component is written between `<!--lithe:ui.Counter {"id":"a","start":2}-->` and `<!--/lithe-->`. The props are the ones the parent gave, as a JSON
  object without `<` and `>` (written `<` and `>`), so no text can end the comment. A component inside an island isn't marked, and a component
  that isn't named in `islands` is rendered as it is. Every component that can be an island calls `Island(name, props) { }` around its body, which does
  nothing in the browser.
- `hydrateIslands { island("ui.Counter") { props -> ... } }` (JS) finds the pairs of comments in the body and hydrates what is between each pair like
  [`hydrate`](#hydration) does for a root: the cursor starts after the first comment, the nodes nothing claimed are removed up to the second one, and
  nothing outside the pair is read. Every island is hydrated before the first failure is thrown, like a page. `IslandData` gives the props of the
  marker as accessors: `plain` reads a `String`, a number or a `Boolean` from the parsed JSON without a serializer, `plainList` a list of those, and
  `prop` and `required` decode any other type with the serializer of its class.
- Markup without parameters goes through `IslandSlot(name, markup)`, which the compiler writes in the declaration of the prop of a component that can be an
  island. On the JVM, inside an island, it writes the markup between `<!--lithe-slot-->` and `<!--/lithe-slot-->` each time the island renders it, and
  a `<template lithe-slot="name">` after `<!--/lithe-->` for each one it doesn't render. Anywhere else it gives the markup as it is. In the browser,
  `IslandData.slot` gives markup that adopts the nodes between the comments while hydrating and keeps a copy of them, and inserts a copy of those, or of
  the template, after. Hydration leaves the comments and the templates where they are.

The two functions an island needs, one per platform, are generated next to its component (`Counter.island.kt`), in its package, so the types its props name
resolve as they do in the component. A build that has no island doesn't generate them.

## Routing

A site is one page, so routing is the one of a single-page app: the component that holds the routes follows the path of the URL and shows the matching
content. A site with a page per route, rendered at build time, is a [Kobweb](#kobweb) one, which owns the routes and mounts Lithe components in its pages.

```html
<script kotlin>
	import io.github.ayfri.lithe.matchRoute
	import web.window.window

	var path by window.route()
</script>

<a href="/">Home</a> <a href="/blog/hello">Post</a>
@if (val post = matchRoute("/blog/:slug", path)) {
	<h1>Post {post["slug"]}</h1>
} @else if (matchRoute("/", path) != null) {
	<h1>Home</h1>
} @else {
	<h1>Not found</h1>
}
```

- `var path by window.route()` is the path of the page, like [a page value](syntax.md#window-document-and-body). Writing it moves to that path. Static rendering
  takes it as `/` and the browser gives the real one once the page is hydrated, so a component that reads it needs the browser.
- `matchRoute(pattern, path)` gives the values of the `:name` segments of a pattern, or null when the path isn't one of its URLs. A `*` as the last segment takes
  the rest as `*`. Trailing slashes count for nothing, and a captured value is decoded.
- `navigate(to, replace, state)` moves to a path from a handler. `state` is kept with the entry of the history and copied by the browser with
  `structuredClone`: a `String`, a `Boolean`, an `Int` or a `Double` come back as they were, and a Kotlin class, list or function doesn't, since the copy keeps
  the fields and not the type. `navigationState<Int>()` reads it back.
- The links of the page need no code: the [Navigation API](https://developer.mozilla.org/docs/Web/API/Navigation_API) turns every same-origin link, back and
  forward into a move that keeps the page loaded. A link to a file (a name with an extension), a download, a form, a reload and a move to a hash are left to the
  browser. Where the browser lacks the API, a link loads its page as usual, which the host has to answer with the page of the app for every route. The dev
  server does it for a path without extension that a browser asks as a page.

A router package is plugged in as a `RouteSource`: `path()` reads where the page is, `listen(change)` calls `change` after each move and gives back what stops
it, and `go(to, replace)` moves. `window.route(source)` follows it like it follows the browser.

## Await

`Await` runs its loader with the coroutine support of the standard library, so the runtime needs no coroutine library.

- On the JVM, the render waits for the loader, which may resume on another thread, then writes `content` or `catch` between the two marker comments. A
  failure without `catch` is thrown by the render.
- In the browser, the loader runs in an effect, so what it reads before its first suspension makes it run again. Each run drops the results of the ones
  before it. A failure without `catch` is reported like an uncaught error.
- While hydrating, the nodes between the markers are left as they are and the loader starts once hydration is over. The first block to show, content,
  `pending` after a change, or `catch`, removes them and builds its own nodes. Adopting them instead would keep the attributes the server wrote on elements
  whose data changed since the build.

## Head

`Head(content)` builds the elements of `content` for the head of the page, the [`<head>`](syntax.md#head) of a component. Each call is a block,
numbered in the order it runs. A component calls it before building its markup, so the block of a component comes before those of the components it
contains. Among the elements with the same key (the `title`, a `meta` by `name`, `property` or `http-equiv`, the canonical `link`), those of the highest
block stay, and a single title.

- On the JVM, `renderPage` returns the elements that stay in `head`. A [site build](development.md#static-sites) writes them at the end of the template's
  `<head>`, without the template's own elements of the same keys.
- In the browser, each block builds its elements apart from the page and puts the winning ones in `document.head`. There is no marker: while hydrating,
  the server elements of a key are replaced by the client ones, and an element without a key takes over the server element equal to it, so a script
  doesn't run twice. The elements the page has for a key that a block first sets after hydration come back once no block sets it. A key set during static
  rendering has none to bring back, since the site build removed it from the template.

## Compose

Compose and Lithe share a page because both write plain DOM. A module that uses Compose enables it in its `module.yaml` and lists the libraries it needs, and
[site builds](development.md#static-sites) and the [dev server](dev-server.md) then run the Compose compiler plugin on it. Compose is opt-in: a site with no
such module ships none of it.

The `runtime-compose` module joins the two. It depends on the runtime and Compose HTML, and a module that lists it enables Compose:

```yaml
dependencies:
  - ../../../runtime
  - ../../../runtime-compose

settings:
  compose: enabled
```

Its package is `io.github.ayfri.lithe.compose`, browser code that static rendering leaves out:

- `composeInto(element) { }` composes into an element until the Lithe block that calls it is disposed, so in a `@mount` block the composition goes with the
  element. It only works inside a component, a `mount`, an `effect` or a `@mount` block.
- `Lithe { }` is a composable that mounts a component in a `div` of its own, which takes the attributes given as `Lithe({ classes("card") }) { }`. The
  component is disposed when the `div` leaves the composition.
- `composeState { value }` is a Compose state that follows the Lithe state the block reads, so a composition that reads it recomposes. The
  [composable tags](syntax.md#composables) pass their arguments this way.

`examples/features/compose` shows both directions:

```html
<script kotlin>
	import io.github.ayfri.lithe.compose.composeInto
</script>

<div @mount={ composeInto(it) { widgets.Counter { Badge() } } }></div>
```

```kotlin
@Composable
fun Counter(nested: context(Ui) () -> Unit) {
	var shown by remember { mutableStateOf(true) }
	Button({ onClick { shown = !shown } }) { Text("Toggle") }
	if (shown) Lithe({ id("nested") }, nested)
}
```

Compose is most of the download of such a site, see [the size of every example](benchmarks.md#examples).

### Kobweb

A [Kobweb](https://github.com/varabyte/kobweb) site is a Gradle project on Compose HTML, so `Lithe { }`, `composeInto` and composable tags work in its pages.
`examples/kobweb` is such a site, on Kobweb 0.25.1, with a server for its API routes.

- The Gradle plugin `io.github.ayfri.lithe` (module `gradle-plugin`) adds the task `compileLithe`, which compiles the `.lithe` files of
  `src/jsMain/kotlin` to the Kotlin of the browser, which `jsMain` compiles with the rest, and their styles to `public/lithe.css`, which the pages link. A
  `.kt` file of the site therefore calls a component: `Lithe { Counter(start = { 3 }) }`. The plugin, `runtime-compose`, `kobweb` and `compiler` come
  from the local Maven repository, where a [publication](development.md#publishing) puts them. The plugin has no marker artifact, so `settings.gradle.kts`
  maps its id to the module `io.github.ayfri.lithe:gradle-plugin`, see the example.
- A `.lithe` file in the package `<group>.pages`, or under it, is a page: the task writes the `@Page` function that Kobweb looks for, which mounts the
  component with `LithePage { }` of the module `kobweb`. Kobweb owns the routes, so the route is the one of the file name and its folders, like a Kotlin file
  with a `@Page` function: `pages/Index.lithe` is `/`, `pages/Docs.lithe` is `/docs` and `pages/blog/Index.lithe` is `/blog/`.
- `<page />` at the top level of a page gives its options, as written values: `route="/me"` is the route instead of the one of the file (`@Page("/me")`),
  `layout=".components.layouts.PageLayout"` its layout (`@Layout`), and `prerender={false}` leaves its content out of what `kobweb export` writes, for
  content that differs per visitor. `ctx.lithe { prerender = false }` in an `@InitKobweb` function changes the default of every page, and `json` the `Json`
  that `apiData` decodes with. `<page />` anywhere else is an error, a Lithe site included, whose single page has no route.
- A component without required props, outside `pages`, also gets a composable of the same name, which takes the attributes of the `div` that holds it. A
  Markdown page of Kobweb renders it like any composable, `{{{ .components.Clicker }}}`, and so does Compose code, `Clicker()`. Where a `Ui` is there,
  Kotlin picks the component: the call the plugin writes names a prop, which the composable doesn't have, since Kotlin finds the two ambiguous otherwise.
- `apiData<T>("quote")` is the value an `@Api` route of the site gives, decoded from JSON, for an `@await`: the routes are functions of `jvmMain` that the
  site writes like any Kobweb one, one file or several. While `kobweb export` writes a page, the JSON goes into the head of the page too, and the first load
  of that HTML reads it from there, so a static site without a server shows it. The export takes its snapshot as soon as the `load` event of the page fires,
  which a `fetch` doesn't hold back, so while it runs `apiData` reads the route synchronously and the value is in the page by then: measured on
  `examples/kobweb`, where a `fetch` made the snapshot hold the `@pending` block in one export of two. The browser of a visitor uses a `fetch`, not the
  `window.api` of Kobweb 0.25.1, which builds its `RequestInit` with `cache` set to `null` under Kotlin 2.4, which `fetch` refuses.
- The site compiles with the Kotlin version of Lithe, because an older compiler isn't guaranteed to read its libraries.
- Leaving a page disposes its components, and coming back mounts new ones.

A Kobweb export renders each page in a headless browser, so the static rendering of Lithe on the JVM has no part in it: the exported HTML holds what the
components rendered there, and the client builds the page again instead of hydrating it. An `@await` of anything else than `apiData` is in the snapshot only
when its value comes before the `load` event.

What isn't possible yet:

- Reading one kind of state from the other without a bridge: Compose `mutableStateOf` doesn't update Lithe markup, and a Lithe `state` read inside a
  composable doesn't recompose it, because each tracks only its own reads. From Lithe to Compose, `composeState` and composable tags are the bridge.
  `Lithe { }` keeps the content of its first composition, so values cross back through callbacks, `key(value) { Lithe { } }`, which mounts a new component,
  or a Lithe `state` that the composable writes.
- A page written in Lithe that takes a route parameter or the page context of Kobweb: the generated function passes neither to the component. A
  `route="{id}"` gives the route, but the component can't read the parameter. A page of that kind is a Kotlin file that mounts a component.
- Calling a component from a `.kt` file of a module that the toolchain also builds, because only Lithe builds generate the Kotlin of a component. The
  example passes it as a lambda from the `.lithe` file.
- Taking the plugin from a remote repository, since no module is published there. The task gives the compiler neither the `const val` names that styles
  inline nor the state of `.kt` files that bindings write.
- Testing Kobweb with the rest: the tests cover Compose HTML, which Kobweb is built on, and no test builds `examples/kobweb`.

## Browser target

Lithe targets Baseline early 2025 without polyfills. The runtime uses `queueMicrotask`, `<template>` and `Text.splitText`. Their status is on
[webstatus.dev](https://webstatus.dev).

The toolchain links `js/app` modules into ES modules with ES2015 classes, one `.mjs` file per Kotlin file, with an entry `hello.mjs`. The link step has no
setting in `module.yaml`: `settings.kotlin.freeCompilerArgs` only reaches the compile step, and the toolchain doesn't minify the output. The link output is under
`build/artifacts/CompiledWebArtifact/<module>js<variant>/kotlin-output` and only the release variant links (`./kotlin build -m hello -v release`).
With the compiler 2.4.21, `hello` gives 55 modules whose imports all resolve. A module that uses Compose gives broken ones: 19 import lines inside the
Compose runtime modules point to files named `...mjs` or `.mjs` (for example `composer/gapbuffer/SlotTable.mjs` imports `./...mjs` for
`composeRuntimeError`), and the browser stops at the first missing module. The exporting files exist (`Composer.mjs`), only the path is wrong. The bug is in
the per-file output of the compiler, not in the toolchain: linking the same klibs per file through the compiler directly gives the same broken imports, and
linking one file per Kotlin module gives none. [Site builds](development.md#static-sites) and the [dev server](dev-server.md) link through the compiler
directly, and site builds [minify](development.md#minification) the result.

## Decisions

- **Own runtime, not the Compose runtime.** On `examples/todo`, a client on a runtime made with Compose is several times larger and slower to hydrate than
  one on this runtime, see [Client size](benchmarks.md#client-size) and [Page load](benchmarks.md#page-load).
- **A component runs once.** Only the lambdas that read state run again, so there is no re-rendering to memoize against. A plain `val` that reads state
  keeps its first value, which the compiler reports.
- **Context parameter over a global.** `Ui` is a context parameter: components stay plain functions, and the JVM renders several pages at once.
- **`kotlin-browser` types.** Components get typed events and elements and current web APIs, which the DOM bindings of the standard library lack.
- **No hydration markers.** The server writes the HTML a person would write, the client matches it by walking the tree. Markers would add bytes to every
  page.
- **Linked subscriptions.** The reactive graph links each source to its readers through linked lists, in the style of alien-signals: a run that reads
  what the previous one read allocates nothing, and leaving a source takes the same time whatever the number of its readers. The measurement behind the
  choice, on 2026-11-26 with nothing else changed: selecting a row of a 10,000 row table takes 179 ms with arrays and 20 ms with links.
  [Table operations](benchmarks.md#table-operations) has the time of the whole runtime.
- **No micro-optimization without an effect.** These change nothing visible in hydration (60 interleaved loads each), so the runtime doesn't have them:
  skipping the space normalizing of class lists, computing the root `style` custom properties with one join, and a disposable interface in place of bound
  references like `::dispose`. The runtime passes lambdas rather than such references for their size: a function reference brings Kotlin's reflection
  support into the client.
- **Cloned rows.** The rows of a `@for` that nest elements, and hold nothing but elements and texts, are cloned from a template, while the rest of the
  page is built element by element, which hydration repairs node by node. The measurement behind the choice, on `benchmarks/table` over 3 alternating runs with nothing else changed:
  creating 10,000 rows takes 92.0 ms element by element and 71.8 ms cloned, 478 ms and 457 ms with style and layout.
- **Inline delegate operators.** Kotlin/JS builds a property object for every read and write of a `by` variable, which no operator of the runtime uses.
  Inline operators leave it apart from the access, and [the site build removes it](development.md#minification). The measurement behind the choice, on
  `benchmarks/table` over 3 alternating runs with nothing else changed: selecting a row of 10,000 takes 9.4 ms with the property objects and 6.4 ms
  without, hydrating 1,000 rows 18.7 ms and 14.9 ms.
- **Property event handlers.** See `on` above, `addEventListener` only serves the events that have no property. Listener modifiers (`once`, `passive`)
  will switch to `addEventListener` with an `AbortSignal`.
- **Compose stays usable, outside the runtime.** Lithe nodes are plain DOM nodes and `hydrate` takes any element, so `runtime-compose` is two short
  functions, and the runtime has no Compose dependency, see [Compose](#compose).

## Bundle size

A [site build](development.md#static-sites) links the whole program into one file with dead code removal, then [minifies](development.md#minification) it. A
[static page](development.md#static-pages-and-islands) ships nothing at all, and a client only carries the blocks its components use: the link drops `@for`, `@await`,
`<head>` and the others when nothing calls them. [Benchmarks](benchmarks.md#client-size) has the sizes.

The runtime's browser code stays away from the parts of the Kotlin library that are large for what they do: a `Regex` (a whole engine), `sortBy`, the text
functions of `String` like `startsWith`, and function references like `::dispose` (reflection support). The [link flags](development.md#link) take care of
the 64-bit integers.
