# Compiler

The `compiler` module turns a `.lithe` file into two Kotlin files, one for the browser and one for static rendering, or reports every error it finds. It is a
dependency-free JVM library in the package `io.github.ayfri.lithe.compiler`. Its main classpath holds the Kotlin standard library only: the runtime is a test
dependency, used to check that the HTML the compiler writes equals the HTML the runtime writes.

```kotlin
val result = compile(LitheSource("src/ui/Counter.lithe", text), CompileOptions(constants = setOf("TABLET"), module = "app"))
result.diagnostics.forEach(::println) // src/ui/Counter.lithe:3:12: message
val component: CompiledComponent? = result.component // js, jvm and the name of the stylesheet constant
```

`parse` runs the front end only and gives the syntax tree. [Static sites](development.md#static-sites) describes the build that calls the compiler.

## Pipeline

1. **Source.** `LitheSource` normalizes the text: no BOM, `\r\n` and `\r` become `\n`, so line numbers match the file. Its `componentName` comes from the file
   name, its `packageName` from the folders after the first path segment (`src/ui/Counter.lithe` is `ui`), its `id` is the path with `/` separators.
2. **Parse.** `MarkupParser` is a hand-written recursive descent over the text. It has no token lexer, because the same character means different things in
   text, in a tag, in a quoted value and in raw text. It builds a sealed tree (`Node`, `Attribute`) where every element carries its `Span`.
3. **Analyze.** `Analyzer` reports what the parser leaves open and rewrites the few nodes where the browser would build another tree than the one rendered.
4. **Whitespace.** `collapse` shrinks the whitespace of the markup like a browser renders it.
5. **Script.** The script is split into statements, and `BrowserCode` finds the ones only the browser can run.
6. **Style.** `StyleCompiler` scopes the selectors, minifies the CSS and turns runtime values into custom properties.
7. **Emit.** `Emitter` writes the Kotlin of each platform.

Kotlin fragments (`{expr}`, conditions, handlers, props) are cut out by one Kotlin-aware scanner that knows strings, string templates, char literals, nested
block comments and backtick identifiers, so a `}` inside a string never closes a fragment. A fragment keeps its source text and its span.

## Errors and warnings

Every error is a `Diagnostic`, printed as `path:line:column: message`. Lines and columns start at 1, columns count UTF-16 units and a tab is one column. The
parser reports an error where it happens and goes on, so one run reports several errors, in source order. The only exception is a Kotlin fragment that never
closes (`{` without its `}`): the parse stops there, because nothing after it can be trusted. [Errors](errors.md) lists every message.

A warning is printed with `warning:` before its message and doesn't stop the compilation:

- A prop, or a script `val`, `var` or `fun`, whose name appears nowhere else in the file is never used. The check reads the whole text, so a name in a comment
  or a string counts, and a destructuring or an `operator fun` is never reported.
- A `var` by `state` that nothing assigns, increments, binds (`::name`) or fills with `@ref` never changes, so a `val` without `state` is enough.
- `@name` for an event browsers don't send only runs for a custom event, so it is usually a typo (`@onClick`). Elements with a `-` in their tag and names
  with a `-` are how custom events are told, and are not reported.
- An `<img>` without `alt` says nothing to screen readers and search engines, `alt=""` marks a decorative image.
- A selector of a `<style>` block never applies when one of its compounds matches no element of the markup, by the test that gives elements the scope
  class. A compound is not reported when the Kotlin of the file names one of its classes or ids, or, for classes, reads `classList` or `className`.
  `:global(...)`, `&`, keyframes and `<style global>` are never reported.
- A plain `val` of the script computed from a prop, a `by` declaration or a function that reads one keeps its first value, so the compiler suggests
  `by derived { }`. A value that is a lambda is not reported, since it reads when it is called.
- A prop or a `by` variable that an `effect` block only reads in a callback never makes the effect run again, so the compiler suggests reading it in the
  effect. A callback is any lambda other than the ones of control flow, of the standard functions that call it at once (`let`, `forEach`, `map`...), of
  `untracked` and of `onDispose`. A name the block assigns is not reported.

Type errors in the Kotlin of a component are reported by the Kotlin compiler against the generated file. With the `sourceMaps` option, off by default,
each generated file comes with a `SourceMap`, `jsMap` and `jvmMap` of the `CompiledComponent`, which gives the place of the `.lithe` source behind a line
and column of it: the exact column for the Kotlin the file holds, and what the compiler wrote around it maps to the tag, attribute or statement it comes
from. A [site build](development.md#compiler-errors) rewrites the places of its log with it.

## What the parser reads

- **Script.** `<script kotlin>` goes at the top level, once, with no other attribute. `import` lines come first, `prop val|var name: Type = default`, with
  a `*` before it for a rest prop, ends at the first line end outside brackets and strings, and every other line is kept verbatim. A prop named like a Kotlin keyword gets backticks in the generated
  code. `package` and `prop` inside a nested block are errors, and so is a default value that continues on the next line without parentheses.
- **Text.** `{` starts an expression. `@` starts a block when no identifier character comes before it and an identifier comes after (`mail@example.com` and
  `@ 5pm` are text). `}` closes a block only when the parser is directly in its content, anywhere else it is text. `<` followed by a letter or `{` starts a
  tag, anything else is text. Character references are the numbers (`&#38;`, `&#x26;`) and `amp lt gt quot apos nbsp copy reg hellip mdash ndash laquo raquo`:
  an unknown name (`&foo;`) is an error and a bare `&` is text. Attribute values decode them too.
- **Blocks.** `@if`, `@when`, `@for`, `@key` and `@await` accept whitespace before `(`. `@html(expr)` and `@name(args)` take none: `@header (note)` is the
  text ` (note)` after `@header`. `@else if` and `@else` are found past whitespace and newlines. In a `@for` header, the first part is the loop and
  `key = expr` is the only other part, and `@else { }` after its block has no condition. A `@when` branch is a Kotlin condition, `->` and a block of markup.
  `@pending { }` and `@catch (name) { }` follow the block of an `@await`, in any order.
  `@val name: Type = value` ends at the first line end outside brackets and strings, takes the whitespace after it, and a next line starting with `.name`,
  `?.`, `?:`, `&&` or `||` is an error. `@fun name(parameter: Type = default) { }` needs a type on every parameter and takes the whitespace after it. `@raw
  { }` counts braces and nothing else. `@name { }` fills a children prop, it is only valid directly between the tags of a component, and `{ user -> ... }`
  there is the default children lambda. A lambda head is a name, names separated by commas, or a parenthesized list, without types.
- **Tags.** Elements are lowercase, components start with an uppercase letter. Attributes are bare names, `name="..."`, `name='...'`, `name=value`,
  `name={expr}`, `{name}`, `{::name}`, `{receiver::name}`, `{*expr}`, `@ref={}`, `@mount={}`, `@raw` and `@event={}`. `/>` closes any element. Void
  elements have no end tag. An end tag that matches an ancestor closes the elements still open in between, each one reported as never closed.
- **Dynamic tags.** `<{expression}>` is an element too, closed by `</>` or `/>`.
- **Attribute values.** `{expr}` is the dynamic part of a quoted value, `$` is text. A braced value with commas outside of brackets, strings and type
  arguments is a list, which keeps every entry in the tree: dropping `null` and blank ones is the job of the code that is emitted.
- **Raw text.** The content of `<script>`, `<style>` and elements with `@raw` is never parsed. It ends at the first end tag with the same name, in any case.
  A top-level `<style>` and a top-level `<style global>` become style blocks, one of each. A nested `<style>` is a plain element.

## What the analyzer checks

- Props: duplicates, a prop named like the change callback of a `prop var` (`onValueChange`), and a children prop named `key`, `await`, `pending` or
  `catch`.
- Variable tags: a lowercase tag is a call when it names something the file declares or imports, is no element of HTML (nor `svg` or `math`), has no
  `@raw` and sits outside `<svg>`, `<math>`, `<template>`, `<noscript>` and `<head>`. What it names has to be a `@fun`, or a prop, `@fun` parameter,
  earlier `@val` or script declaration with a `@Markup` or `@Composable` type. It takes no content, spread, `@ref` or `@mount`. A composable one can't sit
  inside `<p>` or directly in a table part, because it composes into a `<div>`.
- `@name(...)` renders a prop or a `@fun` in scope. `@name` without parentheses is text, and an error when it names a markup prop or a `@fun`. Nothing
  declares `children` on its own, it is an explicit prop.
- Bindings: `::name` and `receiver::name` bind when they name state the markup can follow (see [Two-way binding](syntax.md#two-way-binding)). The build
  reads the `.kt` files of every module for their top-level `var` by `state` or `derived`, and the ones of their classes and objects. An element rejects
  any other reference as `value` or `checked`, a component receives it as a value.
- Components: fills given twice, a fill with the name of an attribute, a default lambda mixed with other content, attribute names that are not Kotlin
  identifiers, and `{*spread}`, `@ref`, `@mount` and `@raw`, which need an element. A bare attribute is `true`.
- Rest props: one `*prop val` per component, without default, typed `Attributes<E>` with an HTML element type. `compile` receives the `componentIndex` of
  the build, and the attributes of a tag its component has no prop for go to its rest prop: each one has to be an attribute of the element, per the
  attribute index of the HTML specification, or an event. A spread of the rest prop sits on an element of its type.
- `@fun`: one name per block, and a name that is no block of the markup. Its markup is read again as the content of the place of each call, so the
  rules of the tree the browser parses back hold where it renders, and a call reports what only its place makes wrong.
- Elements: duplicate attributes, and a `value` attribute on `<textarea>` or `<select>`.
- A bound `value` sits on a text input or a `<textarea>`, a bound `checked` on a checkbox, without the event they own.
- `@html` is the only child of an element.
- `<head>` at the top level of the markup, with its elements, attributes and constant keys (see [Head](syntax.md#head)).
- `@await` outside `<textarea>`, `<title>` and `<head>`.
- The file name: an uppercase identifier that is not one of `Text`, `Element`, `ClonedElement`, `StaticHtml`, `Comment`, `RawElement`, `Choose`, `Each`, `Key`, `Await`,
  `Head`, `Ui` and `Markup`.
- The tree the browser parses back (see [Runtime](runtime.md#html-that-parses-back-to-the-same-tree)): nested `<a>`, `<button>` or `<form>`, a block
  element inside `<p>`, a `<li>`, `<dt>`, `<dd>`, `<option>` or heading the browser would close, `<tr>`, `<td>` and `<th>` outside their table parts, text or
  other elements directly in a table part, elements inside `<textarea>` or `<title>`, an HTML element like `<div>` inside `<svg>` or `<math>`, and dynamic
  content inside `<noscript>` or `<template>`. Rows directly inside a `<table>` get a `<tbody>`, like the browser builds one, the rows a `@fun` called
  there renders included.

## Whitespace

Only ASCII whitespace counts, a no-break space stays. A run becomes one space. A whitespace-only text next to a block-level sibling is removed, and so is any
whitespace-only text between the children of a list, table or `<select>`. The edges of a block-level element, of the file, of the braces of a block and of a
component's content are trimmed, an inline parent keeps one space. Component tags count as inline. `<pre>` and `<textarea>` keep their content exactly except
the first newline after the start tag, which the HTML parser drops, and `<script>` and `<style>` are never touched.

## Browser-only code

The JVM output leaves out what only runs in the browser:

- Statements that call `mount` or `effect` anywhere (`val stop = effect { }`, `fun watch() { effect { } }`, `if (ready) mount { }`), `onDispose` statements,
  element listeners, `@ref`, `@mount` and the listeners of bindings. A prop or a declaration of the script named `mount` or `effect` hides the function.
- Every statement of the script that uses a browser API, directly or through another statement left out: a name imported from `web.*`, `js.*`,
  `org.w3c.*`, `kotlinx.browser.*`, `kotlinx.dom.*`, `kotlin.js.*`, `seskar.*`, `org.jetbrains.compose.web.*` or `io.github.ayfri.lithe.compose.*`, a
  global of Kotlin/JS (`console`, `js`, `Date`, `Promise`, `JSON`, `jsTypeOf`, `undefined`) or a fully qualified `web.` name. Those imports are left out too. A star import of such a package is an error, because the names it brings
  are unknown.
- The body of a component event handler that uses a browser API: the prop keeps an empty lambda.

A declaration that follows a [value of the page](syntax.md#window-document-and-body), such as `val width by window.innerWidth()`, stays as a state of the
value static rendering takes (`val width by state(0)`). `document.activeElement()` and `fullscreenElement()` have none, so they are left out like the
rest. A declaration with a `@Composable` type stays as `val name: Any? = null`, and a prop, parameter or `@val` of such a type is `Any?`, so the markup
and the components that pass it compile.

Markup, props and styles that need one of the names left out are errors, since static rendering has to run them. Loop variables and lambda parameters shadow
those names. A prop whose type or default uses a browser API is an error. The detection reads one file, so a helper declared in a `src@js` Kotlin file isn't
recognized: the Kotlin compiler reports its use in static code.

## Generated code

Each component is one function named after the file, with the `Ui` it renders into as a context parameter, a parameter per prop in order, and a callback
after each `prop var`. Every prop is an accessor, so a component follows what its parent passes:

```kotlin
context(_: Ui)
fun Counter(
	start: (() -> Int)? = null,
	value: (() -> Int)? = null,
	onValueChange: (() -> (Int) -> Unit)? = null,
) {
	val start: Int by prop(start) { 0 }
	var value: Int by bindable(prop(value) { 0 }, onValueChange)
	var count by state(start)
	Element("button", {
		on("click") {
			count++
		}
	}) {
		Text { textOf(count) }
	}
}
```

- A required prop is `name: () -> T`. A default value is computed once, unless it reads state: a `lazy` in the JVM output, where a derived value computes at each read.
- A rest prop is `(() -> Attributes<E>)? = null`, empty when the parent gives nothing, and `E` is `Nothing` in the JVM output. A parent builds an
  `Attributes` with a lambda per attribute and, in the JavaScript output, a block that adds its listeners, which the element that spreads it runs.
- A `@Markup` type of a prop, a `@fun` parameter, a `@val` or a script declaration is rewritten so each of its parameters is an accessor
  (`@Markup (User) -> Unit` is `(() -> User) -> Unit`). Component arguments, fills and `@name(args)` pass lambdas, and a fill reads each parameter through
  a delegate, so markup follows the values it receives.
- An element whose output never changes is one `StaticHtml` string, scope classes included. Adjacent texts and expressions are one `Text`. A text or an
  attribute without any expression, or whose expressions are constant, is written once, the others are lambdas. A constant expression joins literals and the
  names of script `val`s that hold one with operators: a call, a member, a template or a keyword makes it a lambda, because it could read state.
- With `CompileOptions.devLiterals`, which the [development build](dev-server.md#build) of a site sets, the code reads these strings of the markup from
  `__literals`, the [`devLiterals`](runtime.md#node-api) of the component: texts, the literal parts of interpolations, comments, static attribute values
  (the quoted props of a component included), `StaticHtml` chunks and `ClonedElement` templates. `CompiledComponent.literals` holds them, numbered apart
  for each platform, so two files that only differ by them compile to the same Kotlin.
- `CompiledComponent.client` tells what a component asks of the browser: whether it needs it itself, whether it renders a name the build doesn't know, which
  components it renders and which of them it gives content, a function or attributes for a rest prop to. A site build reads it to tell a
  [static page](development.md#static-pages-and-islands) from one with islands. A component that can be an island also has `island`, the two generated
  files that move its props from the build to the browser, and its JVM output marks its content with `Island(name, props) { }`.
- Attributes are written in source order, `class` merged with the scope class, `style` with the custom properties. A list is one `spaced(...)` call. An
  element with a spread writes every attribute in one map, later entries overriding earlier ones.
- Listeners, bindings and element hooks come after the attributes, so a bound input has its `type`, `min` and `max` first. A listener that reads `it` or
  names its parameter is typed from its event and element (`PointerEvent`, an `<input>` event with an `HTMLInputElement` target). An event elements have
  no `on<name>` property for is an `addListener`. A handler written as a reference, `::save` or `form::save`, is the call `save(it)` or `form.save(it)`
  in a listener that names the event.
- `@if` is a `Choose` over the branch index. Kotlin can't smart cast a delegated name, so a branch that checks one (`x != null`, `x is T`, and the `else` of
  `x == null` or `x !is T`) redeclares it with the checked type: `val x by derived { x!! }`.
- `@if (val name = expr)` computes `expr` before the `Choose`, which tests it against `null`, and the branch reads it as `name`. The value is a `derived`
  in the browser and `lazy` in the JVM output, where a derived value computes at each read.
- `@when` is a `Choose` over the index a Kotlin `when` returns. A `val` subject is computed the same way before it. A branch that reads the subject
  redeclares it with the type of its `is` condition, or without `null` after a `null` branch.
- `@fun` is a local function whose parameters are accessors. Kotlin local functions only see what is above them, so each one is written as early as what it
  reads allows.
- In a keyed `@for` whose key is a member of the item (`key = row.id`), a row never changes its key. A text that only reads it, with constants and
  operators, is written once. In the JavaScript output, a comparison of the key with a delegated name (`selected == row.id`) in a text or an element
  attribute is a call of a `keySelector` declared before the `Each`: a change of `selected` then only runs the bindings of the old and the new row. The
  comparison stays as written in a lambda, in an event handler, which can run before the selector follows a write, and as part of a larger operand.
- In the JavaScript output, a `@for` row that is one element with elements inside, and only elements, texts and comments, is a
  [`ClonedElement`](runtime.md#node-api): its template holds the tags, the static texts, the static attributes and the scope classes, a line break stands
  for each text that holds a value, and the lambda wires what is left. A lone element is built on its own, and so is a row that holds a component, a block,
  a spread, a `<{...}>` element, an `<svg>`, a `<math>` or an element whose content the parser reads apart (`<textarea>`, `<pre>`, `<script>`).
- `@for` is an `Each` over `loopItems(items)`, and each name of the pattern is a delegate of the item accessor. With an `@else`, the list goes in a
  local `__list0` that a `Choose` tests and the `Each` reads: derived in the browser, a plain `val` in the JVM output so the expression runs once.
- `@key` is a `Key` over its value, and `@val` a `val name by derived { value }`, `by lazy` in the JVM output.
- `@await` is an `Await` whose first lambda is the expression, followed by `pending`, `catch` and the content. The names of the value and of the error are
  delegates of the accessors the runtime gives. The expression of `@await` and the ones of `val` conditions and subjects are written once.
- A variable tag calls the name with one accessor per attribute, in order: `<view {user} />` is `view({ user })`. A delegated name is wrapped in
  `Key({ view })`, so another function replaces the content.
- A composable tag is a `<div style="display:contents">`. In the JavaScript output its `setup` block makes a `composeState` of the name and of each
  argument, and calls them in a `composeInto`.
- A `<{...}>` element is a `Key` over its name, checked by `tagName`, around an `Element` of that name. It is never `StaticHtml`, and every type selector
  matches it.
- The JavaScript output imports `io.github.ayfri.lithe.dom.*`, the listener functions and page values of the runtime.
- Each `<head>` is a `Head` call before the markup, so the block of a component runs before the ones of the components it contains. Its elements are never
  `StaticHtml` and get no scope class.
- Script statements are written as they are.
- An expression of several lines that a lambda returns is wrapped in parentheses, so Kotlin reads it whole.

## Styles

Every compound of a selector gets the scope class of the component, a hash of its module and path, except `:global(...)` parts and `&`. `@keyframes` and
`<style global>` are not scoped. Only the elements a selector can match get the class: their tag, static classes and ids fit one compound, or they have
dynamic or spread attributes. Class and id names may hold any non-ASCII character. A compound with a CSS escape is taken to match every element.

A value that reads only `const val` names (declared in a `.kt` file of the build) is inlined by the Kotlin compiler in the stylesheet constant. Any other
value becomes a custom property holding its whole token (`${progress * 100}%`, or the whole `url(...)`), set on the outermost elements of the component that
render something and may hold what reads it: an element the last compound of a selector of the rule can match, by the test that gives elements the scope
class. Every outermost element gets it when that isn't known: for a nested rule, a rule in an at-rule, a selector with `:global` or `&`, a selector with a
class or id in a file whose Kotlin sets classes (`classList`, `className`) or ids, or one that can match an element of a `@fun`. A runtime value in a
selector, an at-rule, a property name, a CSS string, the descriptors of `@font-face`, `@property`, `@counter-style` and `@font-palette-values` (which don't
read the custom properties of an element) or `<style global>` is an error. The output is minified.

## Static HTML

`isStatic()` tells whether an element always prints the same HTML, and `toHtml()` writes it with the same bytes as the runtime's HTML writer:
`appendEscaped`, void elements, raw text for `script` and `style`, and the extra newline after `<pre>`, `<textarea>` and `<listing>`. A test renders a corpus
through the runtime and compares the two outputs.

## Limits

- An `@await` expression that needs a browser API isn't possible because static rendering runs it, declare a loader once in `src@jvm` and once in
  `src@js`.
- An element of `<head>` that has no key (see [Head](syntax.md#head)) can't hold Kotlin values yet.
- An element binds the [properties of the table](syntax.md#two-way-binding) only: any other property, `indeterminate`, `files` or the state of a media
  element, isn't possible yet because the runtime has no binding for it. A number is a `Double`, so an `Int` state isn't bound to `valueAsNumber`.
- The server marks the options of a bound `<select>` that have a `value` attribute. An option without one, whose text is its value, isn't marked.
- Two `@fun` that render each other aren't possible because Kotlin local functions only see the ones above them.
- `@html` next to other content isn't possible, it replaces the whole content of its element.
- A component placed directly in a `<table>` must render its own `<tbody>`, `<thead>` or `<tfoot>`: the compiler reads one file at a time, so it can't
  check the rows a component renders.
- The stack trace of an exception thrown during static rendering names the generated files, since only the build log of the Kotlin compiler is mapped back
  to the `.lithe` files.
- Telling that a component follows a state through a method isn't possible because the compiler doesn't know the type of a value: a component reads a state
  of a `.kt` file by naming it or by calling a top-level function that reads it, directly or through others. A method of a class that reads one isn't seen, so
  a component that only calls it stays rendered at build time.
- Giving an island a function or content from a component rendered at build time isn't possible because they can't be written in the page, see
  [islands](development.md#static-pages-and-islands). The component that gives them needs the browser itself.
