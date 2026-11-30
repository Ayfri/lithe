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

A `prop var` is bindable: the component can assign it, and a parent can bind it with `prop={::variable}` (see [two-way binding](#two-way-binding)). It
compiles to a value and a change callback. Without a binding, an assignment stays inside the component until the parent passes another value.

```html
<!-- Slider.lithe -->
<script kotlin>
	prop var value: Int = 0
</script>

<input type="range" value={::value}>
```

```kotlin
context(_: Ui)
fun Slider(value: (() -> Int)? = null, onValueChange: (() -> (Int) -> Unit)? = null)
```

### Rest prop

A `*prop` receives the attributes and events a parent gives that no other prop takes. Its type names the element they are for, and
[`{*attributes}`](#spread) writes them on one:

```html
<!-- ui/Button.lithe -->
<script kotlin>
	import web.html.HTMLButtonElement

	prop val label: String
	*prop val attributes: Attributes<HTMLButtonElement>
</script>

<button class="action" {*attributes}>{label}</button>
```

```html
<script kotlin>
	import ui.Button

	var saving by state(false)
</script>

<Button label="Save" disabled={saving} data-kind="primary" @click={save(it.clientX)} />
```

- The parent is checked against the element: `href` on this `<Button>` is a compile error, because `<button>` has no such attribute. The allowed names are
  the ones the HTML specification gives the element, the ones every element has, `data-*` and `aria-*`. Values aren't typed: they are written like the
  ones of an attribute, so `true` makes a bare one and `false` or `null` leaves it out.
- An event is typed from the element (`it.currentTarget` is an `HTMLButtonElement`). It is added next to the listener the element has for the same event,
  so both run.
- The spread follows the usual rule, the later one wins: the parent's `class` replaces the `class="action"` written before the spread, and an attribute
  written after the spread overrides the parent's. The scope class of the styles stays.
- `style={...}` lists declarations like on an element.
- `attributes` reads as a `Map<String, String?>`: `attributes["title"]` follows the parent's value.
- `Attributes<HTMLElement>` takes the attributes every element has, and spreads on any element. A type shared by several tags takes theirs, such as
  `HTMLTableCellElement` for `<td>` and `<th>`.
- A component has one `*prop`, a `val` without default. Its type is `Attributes` of an HTML element (`HTMLButtonElement`) or of an SVG one
  (`SVGRectElement`, `SVGElement` for any). The attribute names of an SVG element aren't checked, since no table of them is kept.
- Another component receives the whole of it by name, `<Button label="x" {attributes} />`, when its `*prop` has the same name. Spreading it on a component
  or binding one of its attributes isn't possible.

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

A `var` by `derived` can be written, and binds like state. What is written stays until one of the values the block read changes, then the block computes
the value again:

```kotlin
var items by state(listOf("a", "b"))
var selected by derived { items.first() } // `selected = "b"` holds until `items` changes
```

During static rendering, which can't tell what changed, a written value holds while the block still computes what it computed at the write.

`state` and `derived` work in any `.kt` file too, at the top level or in a class or an `object`, which is how components share state:

```kotlin
// Settings.kt
import io.github.ayfri.lithe.derived
import io.github.ayfri.lithe.state

object Settings {
	var volume by state(30)
	val muted by derived { volume == 0 }
}
```

### Effects

`mount { }` runs once in the browser, after the component is hydrated or created. `effect { }` runs in the browser after the first render, and again each
time a state, derived value or prop it read changes. Neither runs during static rendering, so code that needs the DOM or browser APIs goes there.

`onDispose { }` registers a cleanup, in `mount`, `effect` and [`@mount`](#element-references): it runs when the component or the element leaves the page,
and in an effect also before its next run.

```kotlin
import web.dom.document
import web.resize.ResizeObserver
import web.timers.clearTimeout
import web.timers.setTimeout

prop val pageSize: Int

var query by state("")
var width by state(0)
var results by state(emptyList<Result>())

mount {
	val observer = ResizeObserver { entries, _ -> width = entries[0].contentRect.width.toInt() }
	observer.observe(document.body)
	onDispose { observer.disconnect() }
}

effect {
	val text = query // the effect runs again when `query` changes
	val limit = untracked { pageSize } // and not when `pageSize` does
	val timer = setTimeout({ results = search(text, limit) }, 200)
	onDispose { clearTimeout(timer) }
}
```

An effect follows what it reads while it runs. A value only read in a callback that runs later, like the one of a timer, doesn't make it run again, and
the compiler warns about it. `untracked { }` reads a value without following it.

### Browser APIs and static rendering

Browser APIs come from [`kotlin-browser`](https://github.com/JetBrains/kotlin-wrappers) (`web.*` packages) and are imported like any Kotlin declaration.
Static rendering has no browser, so the compiler leaves out of it `mount`, `effect`, `onDispose`, element listeners, `@ref`, `@mount`, and every statement
of the script that uses a browser API, directly or through another statement left out. Nothing needs to be marked. Markup that needs one of these at build time is a compile error:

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

### SVG and MathML

`<svg>` and `<math>` are written in the markup like any element, with expressions, blocks, events and components inside. Attributes keep their case
(`viewBox`), and links take `href`, not `xlink:href`.

```html
<svg viewBox="0 0 100 20">
	@for (point in points, key = point.id) {
		<circle cx={point.x} cy="10" r="4" @click={selected = point.id} />
	}
	<Marker x={position} />
</svg>
```

### Dynamic tags

`<{expression}>` is an element whose name is the value of the expression. It ends with `</>`, or with `/>` without content.

```html
<{"h$level"} class="title">{title}</>
<{if (href == null) "button" else "a"} {href} @click={select()}>{label}</>
```

- It takes the attributes, events and content of an element, and its events are typed for an `HTMLElement`. Bindings and `@raw` aren't possible on it.
- A new name builds the element again, with its content: components inside start over.
- A type selector of the style block, like `h2 { }`, applies to it like to any element.
- The name is letters, digits and `-` after a lowercase letter, and isn't an element whose content the browser reads as text, like `script`, `style` or
  `textarea` (see [`tagName`](runtime.md#node-api)): anything else fails, because it could come from data.
  Outside of `<svg>` and `<math>` it is written in lowercase, because the browser lowercases the names of HTML.
- The compiler can't know the element, so keeping to HTML the browser parses back the same way is up to the component: no content in a void element like
  `br`, and no block element inside `<p>`.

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

HTML comments `<!-- -->` are kept in the output by default, a [build option](development.md#static-sites) removes them.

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

`{name}` alone in a tag is short for `name={name}`, and `{::name}` for `name={::name}`, which is how a [binding](#two-way-binding) of a variable named
like the attribute is written. `{form::name}` is `name={form::name}`.

```html
<script kotlin>
	prop val src: String

	var value by state("")
</script>

<img {src} alt="">
<!-- same as -->
<img src={src} alt="">

<input {::value}>
<!-- same as -->
<input value={::value}>
```

### Lists of values

A quoted value is written as it is, with its `{expr}` parts: `class="btn {variant}"`. A list, `name={a, b, c}`, takes Kotlin expressions separated by commas
on any attribute: `null` and blank entries are dropped and the rest is joined with single spaces, so it is the form for conditional entries. The infix
function `on` from the runtime turns a name into a blank string when its condition is false:

```kotlin
infix fun String.on(condition: Boolean): String = if (condition) this else ""
```

```html
<button class="btn {variant}">Save</button>
<button class={"btn", variant, "active" on active, "disabled" on !enabled, size.cssClass}>Save</button>
<a rel={"noopener", "nofollow" on external} href={url}>Docs</a>
```

With `variant = "primary"`, `active = true`, `enabled = true` and `size.cssClass = "lg"`, the second button renders `class="btn primary active lg"`. A list
never has leading, trailing or doubled spaces. A single expression in braces follows the rules of [values](#values) instead.

### Inline style

`style={...}` builds the `style` attribute from `"property" to value` pairs. A bare identifier is a property named after it, camelCase turned into
kebab-case (`fontSize` is `font-size`). A `null` value leaves the property out. A `Map<String, String?>` works too.

```html
<div style={color, fontSize, "background" to "red", "--gap" to "${gap}px"}>...</div>
<div style={styles}>...</div>
```

With `color = "#333"`, `fontSize = "14px"` and `gap = 8`, the first `div` renders `style="color:#333;font-size:14px;background:red;--gap:8px"`. CSS text goes
in quotes: `style="color: red"`, `style="{css}"`.

### Spread

`{*attrs}` writes every entry of a `Map<String, String?>` as an attribute, a `null` value leaves the attribute out. Attributes written after the spread
override its entries. The [rest prop](#rest-prop) of a component spreads the same way, with its listeners.

```html
<script kotlin>
	prop val extra: Map<String, String?> = emptyMap()
</script>

<input {*extra} type="text">
```

### Events

`@event={...}` attaches a listener. The content is one or more Kotlin statements, where `it` is the event. `@event={e -> ...}` names it.

```html
<button @click={count++}>+</button>
<input @input={name = it.target.value.trim()}>
<form @submit={it.preventDefault(); save()}>
```

Events have no modifiers: `preventDefault()`, `stopPropagation()` and the like are called on the event object, so the handler shows everything it does.

The event object is typed per event and element: `@click` gives a `PointerEvent`, `@input` on an `<input>` gives an `InputEvent` whose target is an
`HTMLInputElement`, so `it.target.value` is a typed `String`. `currentTarget` has the type of the element on every element, `target` on `<input>`,
`<textarea>` and `<select>`, which have no element children. The handler's result is ignored, so a handler can be any expression.

A handler calls what it names. `@click={save()}` calls a function that takes nothing. `@click={::save}` hands the event to a function that takes it,
like `@click={save(it)}`, and `@click={form::save}` is `form.save(it)`:

```html
<script kotlin>
	fun close() { open = false }
	fun pick(event: PointerEvent) { x = event.clientX }
</script>

<button @click={close()}>Close</button>
<canvas @click={::pick}></canvas>
```

The compiler writes the call itself, so the page holds no function reference. A name alone, `@click={save}`, is an error, because it would read the
function without calling it.

Any event name works, custom events included, like the ones of web components. The name is written as it is dispatched, and an event browsers don't send
is a `CustomEvent`, whose `detail` the handler reads:

```html
<sl-select @sl-change={size = it.detail.toString()}></sl-select>
<ul @item-picked={picked++} @focusout={open = false}>...</ul>
```

On an element whose tag has no `-`, a name without one that browsers don't send is a warning, because it is usually a typo.

A component declares its own events as function props, and `@name={...}` on a component passes the `name` prop:

```html
<script kotlin>
	prop val select: (event: SelectEvent) -> Any? = {}
</script>

<li @click={select(SelectEvent(id))}>{label}</li>
```

```html
<Item @select={selected = it.id} />
```

`@select={::pick}` hands the event to `pick`, like on an element, so it needs an event prop that takes one value.

### Element references

`@ref={variable}` stores the DOM element in a `ref` variable, available in `mount` and in event handlers. It is `null` during static rendering.

```html
<script kotlin>
	import web.html.HTMLCanvasElement

	var canvas by ref<HTMLCanvasElement>()

	mount {
		console.log(canvas!!.width)
	}
</script>

<canvas @ref={canvas} width="300" height="150"></canvas>
```

`@mount={ ... }` runs Kotlin code with the element once it is in the page, in the browser only, and `it` is the element. It covers per-element setup without
declaring a variable, and `onDispose` inside it runs when the element leaves the page. `@mount={ element -> ... }` names the element. Both go on elements.

```html
<div @mount={
	val observer = ResizeObserver { entries, _ -> width = entries[0].contentRect.width.toInt() }
	observer.observe(it)
	onDispose { observer.disconnect() }
}>...</div>
```

### Two-way binding

A property reference as a value binds both ways: the element shows the variable, and user input writes back to it. These are bound on an element:

| Attribute | On | Type | The element shows |
|-----------|----|------|-------------------|
| `value` | a text input, `<textarea>` | `String` | The text. |
| `value` | `<select>` | `String` | The option whose value it is. |
| `value` | `<select multiple>` | `List<String>` | The options whose value is in the list. |
| `valueAsNumber` | an input of type `number` or `range` | `Double` | The number, `NaN` for an empty field. |
| `checked` | a checkbox | `Boolean` | The box. |
| `group` | a radio | `String` | Checked when the group is its `value`, and sets the group to it when it gets checked. |
| `group` | a checkbox | `List<String>` | Checked when its `value` is in the list, and adds or removes it when it changes. |
| `open` | `<details>` | `Boolean` | Open or closed. |

```html
<script kotlin>
	class Form {
		var name by state("")
	}

	var accepted by state(false)
	var volume by state(30)
	var plan by state("pro")
	var tags by state(listOf("a"))
	var city by state("lyon")
	val form = Form()
</script>

<input value={form::name}>
<input type="checkbox" checked={::accepted}>
@for (option in listOf("free", "pro"), key = option) {
	<label><input type="radio" name="plan" value={option} group={::plan}> {option}</label>
}
<input type="checkbox" value="a" group={::tags}>
<select value={::city}>
	<option value="paris">Paris</option>
	<option value="lyon">Lyon</option>
</select>
<Slider value={::volume} />
<p>Hello {form.name}</p>
```

A radio or checkbox that binds a `group` needs a `value`, which is what the group holds for it. The server writes `checked` for the ones the state holds, and
`selected` for the options of a `<select>` whose `value` the state holds (an option without a `value` attribute isn't matched). A select whose options change
later keeps the pick of the browser until the state changes.

On a component, `prop={::variable}` binds one of its `prop var`.

Only what the markup can follow is bound:

- `::name` is a prop var, or a `var` by `state`, `derived` or a [scroll position](#window-document-and-body) of the script or of the top level of a `.kt`
  file.
- `receiver::name` is such a `var` of a class or an `object`. The compiler has to see which one from the receiver: an `object`, or a prop, a loop
  variable, a `@val` or a script `val` declared with its type or built by calling the class (`val form = Form()`).

An element that gets any other reference as one of those attributes is a compile error. A component receives it as the value it is, so `sortBy={User::name}`
passes the reference.

### Window, document and body

The script listens to the window, the document and any element with one function per event, named `on` and the event: `window.onkeydown { }`. The event is
`it`, typed. The listener leaves with what added it, so one of a component rendered by an `@if` only listens while it shows.

```html
<script kotlin>
	import web.dom.document
	import web.window.window

	val width by window.innerWidth()
	var scroll by window.scrollY()

	window.onkeydown { if (it.key == "Escape") close() }
	document.onvisibilitychange { pause() }
	document.body.onmouseleave { showExitOffer() }
</script>

<button @click={scroll = 0.0}>Back to top, from {scroll} on a {width} px window</button>
```

- There is a function for every event Kotlin's browser types declare for the window, the document and elements. A custom event takes
  `addListener<CustomEvent<*>>("item-picked") { }` on the same targets.
- A block calls the function, and `=` writes the property of the same name: `window.onclick = ...` is a single handler that never leaves on its own.
- They work in the script of a component, `mount`, `effect` and `@mount`. Elsewhere, such as in an event handler, nothing would remove the listener, so
  calling one is an error.
- A `.kt` file of the browser sources imports them from `io.github.ayfri.lithe.dom`. A component has that import already.

These values follow the page, as a `val` or, for the scroll position, a `var` that scrolls the page when written:

| Value                         | Type       | Static rendering |
|-------------------------------|------------|------------------|
| `window.innerWidth()`         | `Int`      | `0`              |
| `window.innerHeight()`        | `Int`      | `0`              |
| `window.scrollX()`            | `Double`   | `0.0`, writable  |
| `window.scrollY()`            | `Double`   | `0.0`, writable  |
| `document.hidden()`           | `Boolean`  | `false`          |
| `document.activeElement()`    | `Element?` | Browser only     |
| `document.fullscreenElement()`| `Element?` | Browser only     |
| `document.body.clientWidth()` | `Int`      | `0`              |
| `document.body.clientHeight()`| `Int`      | `0`              |
| `window.route()`              | `String`   | `"/"`, writable  |

- With `()` the value follows the page, without it `window.innerWidth` reads it once. `window.route()` is the path of the URL, see [routing](runtime.md#routing).
- Static rendering knows them only when a declaration of the script is the call itself, `val width by window.innerWidth()`. The page takes the real value
  once the component is in it.
- `activeElement()` and `fullscreenElement()` can't be read by the markup because static rendering has no element types, so they serve `effect` and event
  handlers.
- `clientWidth()` and `clientHeight()` work on any HTML element, such as `it.clientWidth()` in `@mount`.
- `{::scroll}` binds a scroll position declared as a `var`.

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
```

`@for` accepts what a Kotlin `for` loop does for lists, ranges, maps, arrays, sequences and strings. `key` identifies each item, so reordering a list moves
its DOM nodes instead of rebuilding them, and two items can't share a key. Without a key an item is identified by its position. The `@else` block of a
`@for` shows while there is no item. It takes no condition.

An item that moves keeps its focus, its selection, its animations and its loading `<iframe>`s, through
[`moveBefore`](https://developer.mozilla.org/docs/Web/API/Element/moveBefore). Keeping them in Safari isn't possible because it lacks `moveBefore`: the
browser takes the focus from an element that leaves its place.

`@key (value)` builds its content again from scratch each time the value changes, compared with `equals`: new elements, new component state, and effects
that start over. Use it when a component must forget what it holds, like a form that moves to another user.

Inside `@if (user != null)` or `@if (shape is Circle)`, joined with `&&` or not, the checked name has its narrowed type, and so does the `@else` of
`x == null` and `x !is T`.

Other checks (`user.avatar != null`) don't narrow anything, so `@if (val name = expr)` names the value they are about: the block shows when it isn't
`null`, and `name` is that value inside it, with its non-null type. It follows what it reads, and works in an `@else if` too.

```html
@if (val avatar = user.avatar) {
	<img src={avatar} alt="">
} @else if (val circle = shape as? Circle) {
	<p>Radius {circle.radius}</p>
}
```

`@when` picks one block like a Kotlin `when`. Each branch is a Kotlin condition, `->` and a block of markup, and nothing shows when no branch matches:

```html
@when (account) {
	is Member -> { <p>Hi {account.name}</p> }
	is Guest if account.visits > 1 -> { <p>Welcome back</p> }
	else -> { <a href="/login">Log in</a> }
}
```

The subject is optional (`@when { count > 9 -> { ... } }`), and can declare a name (`@when (val account = session.account)`). In an `is` branch the subject
has the checked type, and after a `null ->` branch it isn't null, when the subject is a name.

Blocks follow one rule: parentheses hold Kotlin (`@if (x)`, `@row(user)`, `@html(text)`), braces hold markup.

### Loading values

`@await (val name = expression)` runs an expression that can call `suspend` functions, and its first block shows the result. `@pending { }` shows while it
loads, and `@catch (e) { }` when it throws, both optional. Without a value to name, the expression stands alone: `@await (save(draft)) { Saved }`.

```html
@await (val user = loadUser(id)) {
	<p>{user.name}</p>
} @pending {
	<p>Loading...</p>
} @catch (e) {
	<p>Error: {e.message}</p>
}
```

The expression runs again when something it read before its first suspension changes, here `id`: the `@pending` block takes the place of the content, or
the content stays until the new value arrives when there is none. The result of an older run that arrives late is ignored.

During static rendering, the build waits for the value and writes the first block into the HTML, or the `@catch` block when it throws, so the data is in
the page for crawlers. Without `@catch` the build fails. The expression runs on the JVM there, so it can't use a browser API: a loader that differs between
the two platforms is declared once in `src@jvm` and once in `src@js`.

In the browser, a page that was rendered statically keeps what the build wrote while the expression runs again, then builds the block with the new value in
its place. Until then that part of the page is plain HTML: it has no events and no bindings, and the focus or the scroll position inside it don't survive
the replacement. An `@await` inside another one starts again once the outer one has built its block. `@pending` only shows for content the browser creates. When the expression throws and there is no `@catch`, what shows stays and the error is
reported in the console.

`@await` isn't possible inside `<textarea>`, `<title>` and `<head>`.

### Error boundaries

`@try { }` shows its content, and the `@catch { }` after it shows in its place when building or updating the content throws. Without a `@catch`, nothing
shows in its place: `@try { <Chart {data} /> }` skips the content that fails. The head of the `@catch` names the error and the function that builds the
content again, both optional:

```html
@try {
	<Chart {data} />
} @catch { error, retry ->
	<p>The chart failed: {error.message}</p>
	<button @click={retry()}>Try again</button>
}
```

- It takes what throws while the content builds, and what an effect of the content throws while the page updates, a text or an attribute that reads
  a value that throws included. What the rest of the page does stays: only the content leaves, and a sibling is never touched.
- It doesn't take what an event handler throws, nor what a `mount` block or a `@mount` throws once the page is up.
- `retry()` builds the content again from scratch. If that throws again, the fallback shows again. Static rendering has no use for it: it does nothing there.
- When the content throws while the page is rendered at build time, the page holds the fallback (nothing without a `@catch`), and the browser builds the
  content again: if that works, the content takes the place of the fallback. An error in the fallback itself goes up to the next `@try`.
- `error` is a `Throwable` read through an accessor, like the error of an `@await`. `@try` isn't possible in `<head>`.

### Local values

`@val name = value` names a value inside the markup, for what follows it in the same block, nested blocks included. It follows what it reads, like
`by derived { }` in the script.

```html
@for (line in lines, key = line.id) {
	@val total = line.price * line.quantity
	<li class={"line", "large" on (total > 100)}>{line.name}: {total}</li>
}
```

It declares one name, with an optional type (`@val total: Int = ...`). The value ends with its line, unless a bracket or a string is still open, so a
longer one goes in parentheses.

### Local markup

`@fun name(parameter: Type) { ... }` names a piece of markup that takes parameters, and `@name(...)` renders it. It writes nothing where it is declared.

```html
@fun price(amount: Int, currency: String = "EUR") {
	<span class="price">{amount} {currency}</span>
}

@for (line in lines, key = line.id) {
	<li>{line.name} @price(line.amount)</li>
}
<p>Total: @price(total, currency = "USD")</p>
```

- Every parameter has a type, and can have a default value. The markup follows the arguments, like with children props.
- It sees what is around it: props, the script, and the `@val` declared before it in the same block or in an enclosing one.
- The whole block that declares it can render it, nested blocks included, before or after the declaration. It can render itself, which is how a tree is
  written. Two of them can't render each other.
- It renders where it is called, so it holds what fits there: one that holds a `<tr>` is called in a table, one that holds a `<td>` in a row. Markup
  that can't sit at the place of a call is an error at that call.
- A tag can call it too (`<price amount={total} />`), see [components in variables](#components-in-variables).
- `::name` passes it to a component as a `@Markup` prop: `<Table row={::row} />`.
- Between a component's tags it is local to that content, like in any block. [`@name { }`](#passing-children) is what fills a prop.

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

Children are props with a `@Markup` function type, the default ones are called `children`. `@children()` renders them, `@name(args)` renders a named one
with its arguments, and the parentheses are required. The markup follows the arguments: when a value passed to `@row(user)` changes, what reads `user`
updates.

```html
<script kotlin>
	prop val items: List<User>
	prop val header: @Markup () -> Unit
	prop val row: @Markup (User) -> Unit
</script>

<table>
	<tr>@header()</tr>
	@for (user in items, key = user.id) {
		<tr>@row(user)</tr>
	}
</table>
```

## Components in variables

A lowercase tag that names markup renders it. Markup is a [`@fun`](#local-markup), or a name declared with a `@Markup` or
[`@Composable`](#composables) type: a prop, a parameter of a `@fun`, a `@val` or a declaration of the script. Names of HTML elements are the exception.

```html
<script kotlin>
	prop val user: User

	var editing by state(false)
</script>

@fun profile(user: User) {
	<Profile {user} />
}

@fun editor(user: User) {
	<Editor {user} />
}

@val view: @Markup (User) -> Unit = if (editing) ::editor else ::profile

<button @click={editing = !editing}>Edit</button>
<view {user} />
```

- The attributes are passed in the order they are written, and their names aren't passed: `<view {user} />` calls `view({ user })`. Each argument is an
  accessor, like a prop of a component, so what receives it follows the value.
- A tag naming anything else the file declares or imports is an error, a parameter of a children block included because it has no written type.
- A component can't be referenced directly (`::Profile`) because it takes a context parameter, so a `@fun` calls it.
- When the name is a prop, a `by` declaration or a `@val`, its content is built again each time it holds other markup.
- The tag takes no content, spread, `@ref` or `@mount`. A `::name` is passed as the reference it is, without binding.
- A [composable](#composables) differs: it takes plain values, and it keeps its composition while they change.
- A tag named like an HTML element is always that element: `<canvas>` or `<header>` write HTML even when a variable has the name, so a variable used as
  a tag needs another one. Tags inside `<head>`, `<svg>`, `<math>`, `<template>` and `<noscript>` are always elements too.

### Composables

In a module that [enables Compose](runtime.md#compose), a tag composes a name declared with a `@Composable` type.

```html
<script kotlin>
	import androidx.compose.runtime.Composable

	var count by state(0)

	val total: @Composable (Int, String) -> Unit = { value, label -> widgets.Total(value, label) }
</script>

<button @click={count++}>Add</button>
<total {count} label="Total" />
```

- The attributes are passed in the order they are written, as values: `<total {count} label="Total" />` calls `total(count, "Total")` in a composition.
- The composition recomposes when an argument changes, so what the composable `remember`s stays. A name that holds another composable shows that one.
- The composition lives in a `<div style="display:contents">`, which can't sit inside `<p>` or directly in a table part.
- Static rendering writes the empty `<div>`, because composables only run in the browser. A declaration with a `@Composable` type is browser code, and
  a prop of such a type is passed by name: `<Slot view={total} />`.
- The type takes no receiver.

## Head

`<head>` holds elements for the page's head: title, meta tags, canonical link, OpenGraph, JSON-LD. Any component can use it, static rendering moves its
content into the page's head, and values that read state update in the browser when the state changes.

```html
<script kotlin>
	prop val post: Post
</script>

<head>
	<title>{post.title} - Blog</title>
	<meta name="description" content={post.summary}>
	<link rel="canonical" href={post.url}>
</head>

<article>...</article>
```

- `<head>` goes at the top level of the markup, outside every element and block, and takes no attribute. A condition goes inside it.
- It holds `<title>`, `<meta>`, `<link>`, `<script>` and `<style>`, in `@if` and `@for` blocks if needed, with `@val`. Those elements take text and
  attributes, no event, binding or spread. The component's `<style>` block doesn't apply to them. `<base>` and `<meta charset>` go in
  `resources/index.html`, because the browser reads them before the rest of the head.
- These elements replace one another: the `<title>`, a `<meta>` with the same `name`, `property` or `http-equiv`, and the canonical `<link>`. Their
  `name`, `property`, `http-equiv` and `rel` are constant.
- When several components set the same one, the most deeply nested component wins, and between two components that don't contain each other, the last
  rendered one. The one component that wins keeps all its elements, so it can list several `og:image`, but a page has a single title. When it leaves, the
  one it replaced comes back.
- The element of the page's template comes back too once no component sets its key, unless static rendering set that key: the build then takes the
  template's element out of the page, and bringing it back isn't possible yet because the browser never receives it.
- Every other element is added as it is. It can't hold Kotlin values, which isn't possible yet because the browser finds the server element by its
  content.

## Page options

`<page />` gives the options of a file that is a page of a Kobweb site, see [Kobweb](runtime.md#kobweb). It goes at the top level of the file, once, and
holds no content. Kobweb reads the options while it builds, so they are written values.

```html
<page prerender={false} route="/me" layout=".components.layouts.PageLayout" />

<h1>Your account</h1>
```

| Option              | Effect                                                                                                   |
|---------------------|----------------------------------------------------------------------------------------------------------|
| `prerender={false}` | `kobweb export` writes the page without its content, which the browser builds. `prerender` alone is true. |
| `route="..."`       | The route of the page instead of the one of its file, as `@Page("...")` spells it.                       |
| `layout="..."`      | The layout of the page, as `@Layout("...")` spells it.                                                   |

## Style

The `<style>` block is CSS scoped to the component: its selectors only match elements written in this component's markup, not the ones of child
components. The compiler scopes selectors at build time and writes the CSS to a static stylesheet, so no style code runs in the browser.

A selector with a part that matches no element of the markup never applies, and the compiler warns about it. A part stays quiet when the Kotlin of the file
may add its class or id while the page runs: it names it, or reads `classList` or `className`. For elements the markup doesn't write, such as the ones of a
child component, of `@html` or of a `.kt` file that adds classes, write [`:global(...)`](#scope-escapes). The page itself is never an element of a
component: `:root`, `html` and `body` stay scoped like any selector, so the compiler warns about them, and the rules of the page go in a
[`<style global>`](#scope-escapes) block.

### Kotlin values in CSS

`$name` and `${expr}` insert Kotlin values in a style block, like in a Kotlin string template. The value is converted with `toString()`, together with the
text glued to it (`${progress * 100}%` is one value). Several expressions in one `${a, b}` are joined with spaces, without the `null` and blank ones.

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

Each value becomes a CSS custom property: the static stylesheet reads it with `var()`, and the component's root elements that hold an element the rule
styles carry its value in their `style` attribute, which the runtime updates when the state changes. Custom properties inherit, so the styled elements see
it, and no style code is generated. When the markup can't tell what a rule styles, every root element carries the value: a nested rule, a rule in an
at-rule, `:global(...)`, a class or id the Kotlin of the file may set, or an element of a `@fun`.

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

- Inside a tag: `@ref={...}` is an element reference, `@mount={...}` runs with the element once it is in the page, `@raw` marks literal content, and any
  other `@event={...}` is an event.
- In content: `@if`, `@else`, `@when`, `@for`, `@key`, `@await`, `@pending`, `@try`, `@catch`, `@html` and `@raw` are blocks, `@val` declares a local value,
  `@fun` local markup, `@name(...)` renders the children prop or the `@fun` called `name`, and `@name { ... }` between a component's tags fills a children
  prop. Any other `@name` is text. A children prop can't be called `key`.
