# `.lithe` syntax

A `.lithe` file is one component. Its name comes from the file name (`Counter.lithe` is the `Counter` component) and its package from its folder under
`src/`, like a Kotlin file (`src/ui/Counter.lithe` is `ui.Counter`). The file holds an optional `<script kotlin>` block with Kotlin code, the markup, and an
optional `<style>` block.

Only `<script kotlin>` holds the component's Kotlin. Any other `<script>` is part of the markup and is written to the page as-is, its content is never
parsed, so JSON-LD and third-party scripts need no escaping:

```html
<script type="application/ld+json">{"@context": "https://schema.org", "@type": "WebSite"}</script>
<script async src="https://stats.example.com/s.js"></script>
```

A tag starting with an uppercase letter is a component, a lowercase one is an HTML element, or calls a [variable](#components-in-variables) when HTML has
no element of that name. Components of the same package need no import, others are imported in `<script kotlin>` like any Kotlin declaration.

```html
<script kotlin>
	prop val start: Int = 0
	prop val step: Int = 1

	var count by state(start)
	val doubled by derived { count * 2 }
</script>

<button @click={count += step}>{count} × 2 = {doubled}</button>

<style>
	button { padding: .5rem 1rem; }
</style>
```

The compiler turns it into a Kotlin function that runs once and builds the page, where the parts that can change update on their own (see
[generated code](compiler.md#generated-code)):

```kotlin
context(_: Ui)
fun Counter(start: (() -> Int)? = null, step: (() -> Int)? = null) {
	val start: Int by prop(start) { 0 }
	val step: Int by prop(step) { 1 }
	var count by state(start)
	val doubled by derived { count * 2 }
	Element("button", { on("click") { count += step } }) { Text { "${textOf(count)} × 2 = ${textOf(doubled)}" } }
}
```

## Script

The `<script kotlin>` block is Kotlin. Its top-level statements become the body of the component function, in order, and run once.

### Props

Each prop is declared on its own line with `prop val`, typed, with an optional default value. Props become the parameters of the component function, in
declaration order, so a prop without a default value is required. Reading a prop gives the value the parent passes now.

```kotlin
prop val label: String
prop val size: Size = Size.Md
prop val select: (event: SelectEvent) -> Any? = {}
```

A `prop var` is bindable: the component can assign it, and a parent can bind it with `@@` (see [two-way binding](#two-way-binding)). It compiles to a
value and a change callback. Without a binding, an assignment stays inside the component until the parent passes another value.

```html
<!-- Slider.lithe -->
<script kotlin>
	prop var value: Int = 0
</script>

<input type="range" @@value={value}>
```

```kotlin
context(_: Ui)
fun Slider(value: (() -> Int)? = null, onValueChange: (() -> (Int) -> Unit)? = null)
```

### State

State is explicit: `var x by state(initial)` declares a reactive variable. The markup, `derived` blocks and effects that read it update when it changes.
Writing a value equal to the current one does nothing, so a list changes by assigning a new list (`items = items + item`).

A value computed from state is declared with `by derived { }`. It follows whatever its block reads, directly or through a function. A plain `val` is computed
once, when the component is created, and the compiler warns when it reads state or a prop.

```kotlin
var count by state(0)
val doubled by derived { count * 2 }
val label by derived { describe(count) }
```

State shared between components or files is a `state` declared at the top level of any Kotlin file.

### Effects

`mount { }` runs once in the browser, after the component is hydrated or created. `effect(keys) { }` runs in the browser after the first render and again
whenever one of its keys changes. Neither runs during static rendering, so code that needs the DOM or browser APIs goes there.

Cleanup follows one rule everywhere (`mount`, `effect`, `@this`): when the last expression of the block is a lambda without parameters, it runs as cleanup,
when the component leaves the page for `mount`, and before the next run or on leave for `effect`.

```kotlin
import web.dom.document
import web.resize.ResizeObserver
import web.timers.clearTimeout
import web.timers.setTimeout

var width by state(0)
var results by state(emptyList<Result>())

mount {
	val observer = ResizeObserver { entries, _ -> width = entries[0].contentRect.width.toInt() }
	observer.observe(document.body)
	{ observer.disconnect() }
}

effect(query) {
	val timer = setTimeout({ results = search(query) }, 200)
	{ clearTimeout(timer) }
}
```

### Browser APIs and static rendering

Browser APIs come from [`kotlin-browser`](https://github.com/JetBrains/kotlin-wrappers) (`web.*` packages) and are imported like any Kotlin declaration.
Static rendering has no browser, so the compiler leaves out of it `mount`, `effect`, element listeners, `@this`, and every statement of the script that uses a
browser API, directly or through another statement left out. Nothing needs to be marked. Markup that needs one of these at build time is a compile error:

```kotlin
import web.storage.localStorage

fun save() = localStorage.setItem("draft", draft) // browser only, call it from a handler, `mount` or `effect`
```

### Declarations outside the component

The `<script kotlin>` block only holds the component body, plus `import` lines at its top. Classes, helper functions and constants shared by every instance go
in regular `.kt` files next to the component.

```kotlin
import com.example.todo.Todo

prop val todos: List<Todo>
```

## Markup

Markup is HTML. `{expr}` inserts a Kotlin expression as escaped text, in text content and in attribute values.

```html
<a href={user.url} title="Profile of {user.name}">{user.name}</a>
<span class="badge {if (online) "online" else "offline"}">{user.name}</span>
```

Any Kotlin expression works inside `{}`, `if`/`else` and `when` included.

### Values

`null` renders nothing, in text and inside a quoted value. Numbers print like in JavaScript on both sides (`30.0` is `30`), so the page built at build time
matches the one in the browser. A Kotlin string template (`"${price}€"`) follows Kotlin instead.

An attribute given as `name={expr}` follows the type of its value: `null` and `false` leave it out, `true` writes it bare, anything else is written as text.
`aria-*` and `data-*` attributes write `false` as text, since it means something there.

```html
<button disabled={!ready} aria-expanded={open}>Menu</button>
<a href={url}>Docs</a>
```

With `ready = true`, `open = false` and `url = null`, this renders `<button aria-expanded="false">Menu</button> <a>Docs</a>`.

### Whitespace and comments

Runs of spaces, tabs and newlines in markup collapse to a single space in the output, and whitespace between block-level tags is removed, so the
indentation of a `.lithe` file costs nothing. `<pre>` and `<textarea>` keep their content exactly.

HTML comments `<!-- -->` are kept in the output by default, a build option removes them.

### Literal text

`{` starts an expression and `@` at the start of a word starts a block. Text that needs them literally, like code samples, goes in a `@raw { }` block, or
in an element with the `@raw` attribute. Their content is written as text, escaped, and never parsed.

```html
@raw {
	fun greet() { println("@hello") }
}

<pre @raw>val map = mapOf("a" to 1).filter { it.value > 0 }</pre>
```

### Attribute shorthand

`{name}` alone in a tag is short for `name={name}`.

```html
<img {src} {alt}>
<!-- same as -->
<img src={src} alt={alt}>
```

### Space-separated lists

Inside any attribute value, `$name` inserts a variable and `${...}` holds a comma-separated list of Kotlin expressions, converted with `toString()`. `null` and blank
entries are dropped and the rest is joined with single spaces, next to the static text of the value. A single entry is just its value. The same rule
applies in style blocks. The infix function `on` from the runtime turns a name into a blank string when its condition is
false, which makes conditional classes short:

```kotlin
infix fun String.on(condition: Boolean): String = if (condition) this else ""
```

```html
<button class="btn $variant ${"active" on active, "disabled" on !enabled, size.cssClass}">Save</button>
<a rel="noopener ${"nofollow" on external}" href={url}>Docs</a>
```

With `variant = "primary"`, `active = true`, `enabled = true` and `size.cssClass = "lg"`, the button renders `class="btn primary active lg"`. The final value never has leading,
trailing or doubled spaces.

### Inline style

`@style={...}` builds the `style` attribute from `"property" to value` pairs. A bare identifier is a property named after it, camelCase turned into
kebab-case (`fontSize` is `font-size`). A `null` value leaves the property out. A `Map<String, String?>` works too.

```html
<div @style={color, fontSize, "background" to "red", "--gap" to "${gap}px"}>...</div>
<div @style={styles}>...</div>
```

With `color = "#333"`, `fontSize = "14px"` and `gap = 8`, the first `div` renders `style="color:#333;font-size:14px;background:red;--gap:8px"`.

### Spread

`{*attrs}` writes every entry of a `Map<String, String?>` as an attribute, a `null` value leaves the attribute out. Attributes written after the spread
override its entries.

```html
<script kotlin>
	prop val extra: Map<String, String?> = emptyMap()
</script>

<input {*extra} type="text">
```

### Events

`@event={...}` attaches a listener. The content is one or more Kotlin statements, or a lambda when the event object is needed.

```html
<button @click={count++}>+</button>
<input @input={e -> name = e.target.value.trim()}>
<form @submit={e -> e.preventDefault(); save()}>
```

Events have no modifiers: `preventDefault()`, `stopPropagation()` and the like are called on the event object, so the handler shows everything it does.

The event object is typed per event and element: `@click` gives a `PointerEvent`, `@input` on an `<input>` gives an `InputEvent` whose target is an
`HTMLInputElement`, so `e.target.value` is a typed `String`. `currentTarget` has the type of the element on every element, `target` on `<input>`,
`<textarea>` and `<select>`, which have no element children. The handler's result is ignored, so a handler can be any expression.

A component declares its own events as function props, and `@name={...}` on a component passes the `name` prop:

```html
<script kotlin>
	prop val select: (event: SelectEvent) -> Any? = {}
</script>

<li @click={select(SelectEvent(id))}>{label}</li>
```

```html
<Item @select={e -> selected = e.id} />
```

### Element references

`@this={variable}` stores the DOM element in a `ref` variable, available in `mount` and in event handlers. It is `null` during static rendering.

```html
<script kotlin>
	import web.html.HTMLCanvasElement

	var canvas by ref<HTMLCanvasElement>()

	mount {
		console.log(canvas!!.width)
	}
</script>

<canvas @this={canvas} width="300" height="150"></canvas>
```

`@this={ element -> ... }` runs a lambda with the element once it is in the page, in the browser only. Its last expression can be a lambda without
parameters, which runs as cleanup when the element leaves the page. It covers per-element setup without declaring a variable. A value starting with
`parameter ->` is a setup lambda, any other value is a `ref` variable.

```html
<div @this={ element ->
	val observer = ResizeObserver { entries, _ -> width = entries[0].contentRect.width.toInt() }
	observer.observe(element)
	{ observer.disconnect() }
}>...</div>
```

### Two-way binding

`@@prop={variable}` binds a property to a state variable in both directions: the element shows the variable, and user input writes back to it. On an element,
`@@value` binds the `String` of a text input or `<textarea>` and `@@checked` the `Boolean` of a checkbox.

```html
<script kotlin>
	var name by state("")
	var accepted by state(false)
</script>

<input @@value={name}>
<input type="checkbox" @@checked={accepted}>
<p>Hello {name}</p>
```

On a component, `@@prop={variable}` binds one of its `prop var`: `<Slider @@value={volume} />`.

### Raw HTML

`{expr}` always escapes. `@html(expr)` inserts the string as HTML, without escaping, so it must never receive untrusted input.

```html
<article>@html(post.renderedMarkdown)</article>
```

### Control flow

Blocks start with `@`, take a Kotlin expression in parentheses, and use Kotlin braces.

```html
@if (user != null) {
	<p>Hi {user.name}</p>
} @else if (guest) {
	<p>Hi guest</p>
} @else {
	<a href="/login">Log in</a>
}

@for (item in items, key = item.id) {
	<li>{item.name}</li>
} @else {
	<li>Nothing yet</li>
}

@key (user.id) {
	<ProfileForm {user} />
}

@await (loadUser(id)) {
	<p>Loading...</p>
} @then { user ->
	<p>{user.name}</p>
} @catch { e ->
	<p>Error: {e.message}</p>
}
```

`@for` accepts what a Kotlin `for` loop does for lists, ranges, maps, arrays, sequences and strings. `key` identifies each item, so reordering a list moves
its DOM nodes instead of rebuilding them, and two items can't share a key. Without a key an item is identified by its position. The `@else` block of a
`@for` shows while there is no item. It takes no condition.

`@key (value)` builds its content again from scratch each time the value changes, compared with `equals`: new elements, new component state, and effects
that start over. Use it when a component must forget what it holds, like a form that moves to another user.

Inside `@if (user != null)` or `@if (shape is Circle)`, joined with `&&` or not, the checked name has its narrowed type, and so does the `@else` of
`x == null` and `x !is T`. Other checks (`user.avatar != null`) don't narrow a prop or a `by` variable: declare a `val` derived from it instead.

The first block of `@await` shows while the value loads, `@then` receives the value, `@catch` the error, and both are optional. A block that takes a
parameter right after `@await` is the `@then` block, for the short form without a loading state:

```html
@await (loadUser(id)) { user ->
	<p>{user.name}</p>
}
```

During static rendering, the build waits for the value and writes the `@then` or `@catch` content into the HTML, so the data is in the page for crawlers
and the loading state only shows when the value loads in the browser.

Blocks follow one rule: parentheses hold Kotlin (`@if (x)`, `@row(user)`, `@html(text)`), braces hold markup.

### Local values

`@val name = value` names a value inside the markup, for what follows it in the same block, nested blocks included. It follows what it reads, like
`by derived { }` in the script.

```html
@for (line in lines, key = line.id) {
	@val total = line.price * line.quantity
	<li class="line ${"large" on (total > 100)}">{line.name}: {total}</li>
}
```

It declares one name, with an optional type (`@val total: Int = ...`). The value ends with its line, unless a bracket or a string is still open, so a
longer one goes in parentheses.

## Children

### Passing children

An attribute on a component is a prop, `{name}` and `name={expr}` work like on an element, and a bare attribute is `true` (`<Button disabled>` is
`<Button disabled={true}>`).

The content between a component's tags is its default children. A lambda with parameters receives values from the component.

```html
<Card>
	<p>Plain content</p>
</Card>

<List items={users}> { user ->
	<li>{user.name}</li>
} </List>
```

`@name { ... }` inside a component's tags fills the children prop called `name`, so a component can take several of them.

```html
<Table items={users}>
	@header {
		<th>Name</th>
	}
	@row { user ->
		<td>{user.name}</td>
	}
</Table>
```

### Rendering children

Children are props with a `@Markup` function type, the default ones are called `children`. `@children` renders them, `@name(args)` renders a named one
with its arguments. The markup follows the arguments: when a value passed to `@row(user)` changes, what reads `user` updates.

```html
<script kotlin>
	prop val items: List<User>
	prop val header: @Markup () -> Unit
	prop val row: @Markup (User) -> Unit
</script>

<table>
	<tr>@header</tr>
	@for (user in items, key = user.id) {
		<tr>@row(user)</tr>
	}
</table>
```

## Components in variables

A lowercase tag that names something the file declares or imports calls what it holds: a prop, a declaration of the script, a loop variable, a parameter of a
children block or a `@val`. Names of HTML elements are the exception.

```html
<script kotlin>
	prop val user: User

	var editing by state(false)

	fun profile(user: () -> User) = Profile(user = user)
	fun editor(user: () -> User) = Editor(user = user)

	val view by derived { if (editing) ::editor else ::profile }
</script>

<button @click={editing = !editing}>Edit</button>
<view {user} />
```

- The attributes are passed in the order they are written, and their names aren't passed: `<view {user} />` calls `view({ user })`. Each argument is an
  accessor, like a prop of a component, so what receives it follows the value. A `@Markup` prop is such a function too.
- A component can't be referenced directly (`::Profile`) because it takes a context parameter, so the variable holds a function or a lambda that calls it.
- When the name is a prop, a `by` declaration, a loop variable or a `@val`, its content is built again each time it holds another function.
- The tag takes no content, spread, `@@`, `@this` or `@style`.
- A tag named like an HTML element is always that element: `<canvas>` or `<header>` write HTML even when a variable has the name, so a variable used as
  a tag needs another one. Tags inside `@head`, `<svg>`, `<math>`, `<template>` and `<noscript>` are always elements too.

## Head

`@head { }` holds elements for the page's `<head>`: title, meta tags, canonical link, OpenGraph, JSON-LD. Any component can use it, static rendering
moves its content into the page's `<head>`, and values that read state update in the browser when the state changes.

```html
<script kotlin>
	prop val post: Post
</script>

@head {
	<title>{post.title} - Blog</title>
	<meta name="description" content={post.summary}>
	<link rel="canonical" href={post.url}>
}

<article>...</article>
```

- `@head` goes at the top level of the markup, outside every element and block. A condition goes inside it.
- It holds `<title>`, `<meta>`, `<link>`, `<script>` and `<style>`, in `@if` and `@for` blocks if needed, with `@val`. Those elements take text and attributes, no
  event, binding or spread. The component's `<style>` block doesn't apply to them. `<base>` and `<meta charset>` go in `resources/index.html`, because the
  browser reads them before the rest of the head.
- These elements replace one another: the `<title>`, a `<meta>` with the same `name`, `property` or `http-equiv`, and the canonical `<link>`. Their
  `name`, `property`, `http-equiv` and `rel` are constant.
- When several components set the same one, the most deeply nested component wins, and between two components that don't contain each other, the last
  rendered one. The one component that wins keeps all its elements, so it can list several `og:image`, but a page has a single title. When it leaves, the
  one it replaced comes back.
- The element of the page's template comes back too once no component sets its key, unless static rendering set that key: the build then takes the
  template's element out of the page, and bringing it back isn't possible yet because the browser never receives it.
- Every other element is added as it is. It can't hold Kotlin values, which isn't possible yet because the browser finds the server element by its
  content.

## Style

The `<style>` block is CSS scoped to the component: its selectors only match elements written in this component's markup, not the ones of child
components. The compiler scopes selectors at build time and writes the CSS to a static stylesheet, so no style code runs in the browser.

### Kotlin values in CSS

`$name` and `${expr}` insert Kotlin values in a style block, like in a Kotlin string template. The value is converted with `toString()`, together with the
text glued to it (`${progress * 100}%` is one value).

```html
<script kotlin>
	prop val accent: Color
	var progress by state(0.3)
</script>

<div class="bar"><span></span></div>

<style>
	.bar { background: $accent; }
	.bar span { width: ${progress * 100}%; }
</style>
```

Each value becomes a CSS custom property: the static stylesheet reads it with `var()`, and the component's root elements carry its value in their `style`
attribute, which the runtime updates when the state changes. Custom properties inherit, so every element of the component sees them, and no style code is
generated.

```css
.bar.l-x7{background:var(--l-x7-0)}.bar.l-x7 span.l-x7{width:var(--l-x7-1)}
```

```html
<div class="bar l-x7" style="--l-x7-0:#e63946;--l-x7-1:30%"><span class="l-x7"></span></div>
```

Compile-time constants (`const val` of a `.kt` file) are inlined in the stylesheet instead, and they are the only values allowed where CSS custom properties do not work:
selectors and `@media` / `@container` conditions. Any other value there is a compile error.

```kotlin
// Breakpoints.kt
const val TABLET = 768
```

```html
<style>
	@media (width >= ${TABLET}px) {
		.grid { grid-template-columns: repeat(2, 1fr); }
	}
</style>
```

### Scope escapes

`:global(...)` opts a selector out of scoping, to style children or the page. A `<style global>` block is not scoped at all, every selector in it
applies to the whole page, and it goes to the same static stylesheet.

```html
<p>Scoped paragraph</p>
<Markdown text={body} />

<style>
	p { color: steelblue; }
	.content :global(h2) { margin-block: 2rem 1rem; }
	:global(body) { margin: 0; }
</style>

<style global>
	html { color-scheme: light dark; }
	body { font-family: system-ui, sans-serif; }
</style>
```

## The `@` sign

- Inside a tag: `@this={...}` is an element reference, `@this={ element -> ... }` an element setup lambda, `@raw` marks literal content, any other
  `@event={...}` is an event, `@@prop={...}` a two-way binding, `@style={...}` the inline style.
- In content: `@if`, `@else`, `@for`, `@key`, `@await`, `@then`, `@catch`, `@html`, `@raw` and `@head` are blocks, `@val` declares a local value, any other
  `@name` renders the children prop `name`, and `@name { ... }` between a component's tags fills it. A children prop can't be called `key`.
