# Compile errors and warnings

Every error and warning of the Lithe compiler, by the step that reports it. In the messages below, words like `tag`,
`name` or `path` stand for what the code holds.
The errors of the Kotlin compiler are its own and aren't listed here. The messages of the site build, the dev server and
the running app are in
[Build, dev server and runtime errors](/docs/reference/build-errors).

{{{ .components.docs.TableFilter }}}

A diagnostic of the compiler names the file, line and column. Lines and columns start at 1, and a tab counts as one
column:

```text
app/src/App.lithe:12:8: `@catch` takes the name of the error, write `@catch (e) { }`
app/src/App.lithe:4:2: warning: `total` is never used [unused-declaration]
```

- A [site build](/docs/sites/static-sites) prints them in its log, the [dev server](/docs/sites/dev-server#error-panel)
  lists them in the browser, and an
  [editor](/docs/tooling/editors) shows them as you type.
- An error stops the build, a warning doesn't, and [can be silenced](#silencing-a-warning).
- The compiler reports an error where it happens and goes on, so one run reports several, in source order. The only
  exception is a Kotlin fragment that
  never closes, `{` without its `}`: the compiler stops there, because nothing after it can be trusted.

## Syntax

### Script block

| Message                                                                                                                             | Cause                                                     |
|-------------------------------------------------------------------------------------------------------------------------------------|-----------------------------------------------------------|
| a component has one `*prop`, which receives every attribute no other prop takes                                                     | A second `*prop`.                                         |
| a `*prop` is a `val` because the parent builds what it holds                                                                        | `*prop var`.                                              |
| a `*prop` is typed with the element that takes the attributes, such as `Attributes<HTMLButtonElement>` or `Attributes<HTMLElement>` | Any other type.                                           |
| a prop is written `prop val name: Type`, its name an identifier                                                                     | A `prop val` or `prop var` line has no plain name.        |
| a prop needs a type, write `prop val name: Type`                                                                                    | The prop has no `: Type`.                                 |
| a `*prop` takes no default because it is empty when the parent gives nothing                                                        | A `*prop` with `=`.                                       |
| imports go at the top of `<script kotlin>`                                                                                          | An `import` comes after other code.                       |
| `{*name}` holds the attributes of `<tag>`, which `<other>` doesn't take                                                             | The rest prop is spread on an element of another type.    |
| only one `<script kotlin>` block is allowed                                                                                         | The file has a second one.                                |
| `package` isn't possible in `<script kotlin>` because the package comes from the folder of the file                                 | The script declares a package.                            |
| props are declared at the top level                                                                                                 | A prop is declared inside a function, a class or a block. |
| `<script kotlin>` goes at the top level of the file                                                                                 | The block is inside an element or a block of the markup.  |
| `<script kotlin>` takes no other attribute                                                                                          | An attribute sits next to `kotlin`.                       |
| the default of `name` reads `other`, which isn't set yet: a default reads the props declared before its own                         | A prop default names its own prop or a later one.         |
| the default value continues on the next line, wrap it in parentheses                                                                | A default value spans two lines.                          |

### Brackets and strings

These come from reading the Kotlin of the script and of the markup.

| Message                              | Cause                                                           |
|--------------------------------------|-----------------------------------------------------------------|
| `bracket` is never closed            | A `{`, `(`, `[` or string has no end.                           |
| expected `bracket` but found `other` | A closing bracket doesn't match the one that is open.           |
| expected `character`                 | A character the syntax needs is missing, like the `>` of a tag. |
| unexpected `bracket`                 | A closing bracket has no opening one.                           |

### Tags

| Message                                                                                 | Cause                                                                                             |
|-----------------------------------------------------------------------------------------|---------------------------------------------------------------------------------------------------|
| `<!--` followed by `<script` makes the browser read past `</script>`                    | A `<script>` of the markup holds both without `-->` between, write `<` as `\u003c` in the string. |
| `name` isn't a valid tag name                                                           | An element name holds `_`, or a component name holds `-`.                                         |
| `name:` isn't a valid tag name                                                          | A tag name has a `:`.                                                                             |
| only one `<page>` is allowed                                                            | The file has a second `<page />`.                                                                 |
| only one `<style>` block is allowed                                                     | The file has a second `<style>`.                                                                  |
| only one `<style global>` block is allowed                                              | The file has a second `<style global>`.                                                           |
| `<page>` belongs to a file of the package `group.pages`                                 | The Gradle plugin compiles a file outside the pages of the Kobweb site that has a `<page />`.     |
| `<page>` goes at the top level of the file                                              | The [page options](/docs/sites/kobweb#page-options) are inside an element or a block.             |
| `<page>` holds nothing, write `<page ... />`                                            | `<page>` has content or an end tag.                                                               |
| `<page>` is read by the pages of a Kobweb site only                                     | A Lithe site, or a Gradle site without Kobweb, has a file with a `<page />`.                      |
| `<page>` takes `prerender={false}`, `route="..."` and `layout="..."`, as written values | Another attribute, or a value computed by Kotlin.                                                 |
| `@raw` isn't possible on `<{...}>`                                                      | A [dynamic tag](/docs/components/markup#dynamic-tags) takes no raw content.                       |
| stray `</tag>`                                                                          | An end tag closes nothing.                                                                        |
| `<tag>` is a void element, it has no end tag                                            | An end tag follows an element like `<br>` or `<img>`.                                             |
| `<tag>` is never closed                                                                 | An element or a component has no end tag.                                                         |
| the comment is never closed                                                             | `<!--` has no `-->`.                                                                              |
| the name of a `<{...}>` tag can't be empty                                              | `<{}>` holds no expression.                                                                       |
| the tag is never closed, expected `>`                                                   | The file ends inside a tag.                                                                       |
| unknown character reference `&name;`                                                    | The entity isn't one of HTML.                                                                     |

### Attributes and expressions

| Message                                                                                                                                   | Cause                                                               |
|-------------------------------------------------------------------------------------------------------------------------------------------|---------------------------------------------------------------------|
| a braced attribute is a plain name, `::name` or `*expr`, write `name={expr}` for an expression                                            | `{a.b}` is used as an attribute.                                    |
| a tag has no `@name`, write `onname { ... }` to listen to an event                                                                        | Only `@ref`, `@mount` and `@raw` start with `@` in a tag.           |
| an expression can't be empty, a literal brace goes in a `@raw { }` block                                                                  | `{}` in the markup.                                                 |
| expected `{`                                                                                                                              | The value of an event or directive isn't in braces.                 |
| expected an attribute name after `@`                                                                                                      | `@` is alone in a tag.                                              |
| `@name` needs a value, write `={...}`                                                                                                     | `@ref` or `@mount` has no `={ }`.                                   |
| `onevent { ::name }` does nothing with the function, write `onevent={::name}` to call it with the event                                   | A block holds a reference, which would never run.                   |
| `onevent { name }` reads `name` without calling it, write `onevent { name() }`, or `onevent={::name}` for a function that takes the event | A handler is a name alone, which would never run.                   |
| `onevent={...}` takes a function, `::save` or `event -> save(event)`, write `onevent { ... }` to run code                                 | The value of the event of an element is code instead of a function. |
| `@ref` takes the variable that holds the element, write `@mount={ }` to run code with it                                                  | `@ref` is given a lambda with parameters.                           |
| the attribute value is never closed                                                                                                       | A quote has no end.                                                 |
| unexpected `character` in a tag                                                                                                           | A character that can't start an attribute.                          |

### Blocks

| Message                                                                                                    | Cause                                                                                  |
|------------------------------------------------------------------------------------------------------------|----------------------------------------------------------------------------------------|
| `{` is never closed                                                                                        | A block has no `}`.                                                                    |
| a branch of `@when` is written `condition -> { }`                                                          | A branch has no arrow or no braces.                                                    |
| a `@for` header is `item in items`                                                                         | The header has no `in`.                                                                |
| a local value is written `@val name = value`, or `@val name: Type = value`                                 | An `@val` has no name or value.                                                        |
| a parameter of `@fun` needs a type, write `name: Type`                                                     | A parameter has no type.                                                               |
| `@catch` has no `@await` or `@try` before it                                                               | A stray `@catch`.                                                                      |
| `@catch` of a `@try` names the error and the function that tries again, write `@catch { error, retry -> }` | The head names more than two things, or something that isn't a name.                   |
| `@catch` takes the name of the error, write `@catch (e) { }`                                               | The parentheses don't hold a name.                                                     |
| duplicate `@catch`                                                                                         | An `@await` has two.                                                                   |
| duplicate `@pending`                                                                                       | An `@await` has two.                                                                   |
| `@else` has no `@if` before it, and a `@for` only takes `@else { }`                                        | A stray `@else`.                                                                       |
| expected `(` after `@keyword`                                                                              | `@if`, `@for`, `@when` or `@key` has no parentheses.                                   |
| `@file:Suppress` goes at the top level of the file                                                         | It is inside an element or a block.                                                    |
| `@file:Suppress` goes at the top of `<script kotlin>`                                                      | A prop or a statement comes before it.                                                 |
| local markup is written `@fun name(value: Type) { }`                                                       | An `@fun` has no name or parentheses.                                                  |
| `@name { }` fills a children prop of a component, it only works between the tags of a component            | A fill sits elsewhere.                                                                 |
| `NAME` is a warning of Kotlin, silence it in the script or with `@file:Suppress`                           | `@Suppress` in the markup only silences the [warnings of Lithe](#silencing-a-warning). |
| only `key = ...` can follow the loop header                                                                | `@for (x in y, ...)` holds something else than a key.                                  |
| `@pending` has no `@await` before it                                                                       | A stray `@pending`.                                                                    |
| `@Suppress` goes before an element, a component, a block or an expression                                  | Text, an end tag or nothing follows it.                                                |
| `@Suppress` takes the names of warnings as text, `@Suppress("unused-prop")`                                | A name without quotes, or a `const val`.                                               |
| the value of `@val` continues on the next line, wrap it in parentheses                                     | The value spans two lines.                                                             |
| `@try` isn't possible in `<head>`, put the `<head>` in a component inside the `@try`                       | A `@try` inside `<head>`.                                                              |

## Components and markup

### Names and props

| Message                                                                                                                                                                         | Cause                                                                                                                                                                                                                               |
|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| a children prop can't be called `name` because `@name` is a block, rename it                                                                                                    | A `@Markup` prop is called `key`, `await`, `pending`, `catch`, `html` or `raw`.                                                                                                                                                     |
| `attribute={value}` can't bind: only a `prop var`, a `var` by `state` or `derived`, or such a property of a class or `object` the compiler can tell from the receiver, is bound | The target of a [binding](/docs/components/bindings) can't be written.                                                                                                                                                              |
| duplicate prop `name`                                                                                                                                                           | Two props share a name.                                                                                                                                                                                                             |
| `name` is reserved by the runtime, rename the file                                                                                                                              | The name is one of `Text`, `Element`, `ClonedElement`, `StaticHtml`, `Comment`, `RawElement`, `Choose`, `Each`, `Key`, `Await`, `Head`, `Try`, `Island`, `IslandSlot`, `Attributes`, `RestAttribute`, `ServerPage`, `Ui`, `Markup`. |
| `onNameChange` is the change callback generated for `prop var name`                                                                                                             | A prop has the name of a generated callback.                                                                                                                                                                                        |
| the file name `name` must be an uppercase identifier because it names the component                                                                                             | Like `my-card.lithe` or `card.lithe`.                                                                                                                                                                                               |

### Using components

| Message                                                                                                         | Cause                                                                                      |
|-----------------------------------------------------------------------------------------------------------------|--------------------------------------------------------------------------------------------|
| `{*...}` isn't possible on a component because a component is not an element                                    | A spread on a component.                                                                   |
| `attribute` can't be bound because `<Name>` has no prop of that name, and attributes of a `*prop` are only read | `{::name}` for an attribute that goes to the rest prop.                                    |
| duplicate attribute `name`                                                                                      | The same attribute twice on a tag.                                                         |
| `<Name>` has no prop `attribute`, and `<tag>`, which takes its other attributes, has no attribute of that name  | An unknown name given to a component with a [rest prop](/docs/components/files#rest-prop). |
| `name` is filled twice                                                                                          | Two `@name { }` blocks.                                                                    |
| `name` is given both as an attribute and as a fill                                                              | The prop gets two values.                                                                  |
| `name` isn't a valid prop name because a prop is a Kotlin identifier                                            | Like `data-id` on a component.                                                             |
| `name` isn't possible on a component because a component is not an element                                      | `@ref`, `@mount`, `style={...}` or `@raw` on a component.                                  |
| `rest` is given by name, so `<Name>` takes no other attribute for it                                            | The rest prop is passed and loose attributes too.                                          |
| the default children are given twice, by a `{ params -> }` lambda and by loose content                          | Both forms between the tags.                                                               |

### Local markup and variable tags

| Message                                                                                                                           | Cause                                                                    |
|-----------------------------------------------------------------------------------------------------------------------------------|--------------------------------------------------------------------------|
| `{*...}` isn't possible on `<name>` because it calls a variable, which takes its attributes as arguments                          | A spread on a variable tag.                                              |
| `@fun first` and `@fun second` can't render each other because Kotlin local functions only see the ones above them                | Two local markups call each other.                                       |
| `@fun name` is declared twice in the same block                                                                                   | Two local markups share a name.                                          |
| `@html` must be the only child of an element because it replaces the whole content of that element                                | `@html(...)` sits next to other content.                                 |
| local markup can't be called `name` because `@name` is a block, rename it                                                         | An `@fun` is called `key`, `await`, `pending`, `catch`, `html` or `raw`. |
| `<name>` calls the variable `name`, so it takes no content                                                                        | A variable tag has children.                                             |
| `<name>` can't render `name` because only a `@fun` or a name declared with a `@Markup` or `@Composable` type is rendered by a tag | A lowercase tag names a variable that isn't markup.                      |
| `<name>` composes into a `<div>`, which can't sit inside `<p>` or directly in a table part                                        | A tag of a composable sits where its `<div>` host can't.                 |
| `name` isn't possible on `<name>` because it calls a variable, which takes its attributes as arguments                            | `@ref` or `@mount` on a variable tag.                                    |
| `@name(...)` renders a prop or a `@fun`, and none is named `name` here                                                            | Nothing of that name is in scope.                                        |
| `@name` renders here, above a `@val` that `@fun name` needs, move the `@val` up                                                   | The call sits above a value the `@fun` reads.                            |
| `@name` renders markup with parentheses, write `@name()`                                                                          | A prop or `@fun` is written without parentheses.                         |

## HTML structure

The browser parses the server page before the client hydrates it, so markup it would rearrange is an error. These
messages end with
`so the page would not match what was rendered`. When the markup sits in a `@fun` and only the place of a call makes it
wrong, the message is at that call
and starts with ``in `@name`,``.

| Message                                                                               | Cause                                                                          |
|---------------------------------------------------------------------------------------|--------------------------------------------------------------------------------|
| `<tag>` can't sit inside another `<tag>` because the browser splits them              | `<a>`, `<button>` or `<form>` inside itself.                                   |
| `<tag>` can't sit inside `<heading>` because the browser closes the heading before it | A heading inside a heading.                                                    |
| `<tag>` can't sit inside `<open>` because the browser closes `<open>` before it       | Like `<li>` directly inside `<li>`.                                            |
| `<tag>` can't sit inside `<p>` because the browser closes the paragraph before it     | A block element in a paragraph.                                                |
| `<tag>` can't sit inside `<svg>` because the browser moves it out                     | An HTML element inside `<svg>` or `<math>`.                                    |
| `<tag>` must sit in `<parent>` because the browser drops or moves it elsewhere        | Like `<td>` outside a table row, or `<caption>` and `<tbody>` outside a table. |

### Other messages

These don't have that ending:

| Message                                                                                                    | Cause                                                   |
|------------------------------------------------------------------------------------------------------------|---------------------------------------------------------|
| `<child>` can't sit directly in `<tag>` because the browser would build another tree than the one rendered | A wrong child of a table element.                       |
| dynamic content inside `<tag>` isn't possible because it is not part of the DOM tree                       | Kotlin inside `<template>` or `<noscript>`.             |
| `<select>` has no `value` attribute, set `selected` on its option                                          | `value` on a `<select>`.                                |
| `<tag>` only holds text because the browser reads its content as text                                      | An element inside `<textarea>`, `<title>` and the like. |
| text can't sit directly in `<tag>` because the browser moves it out of the table                           | Text in `<table>` or `<tr>`.                            |
| `<textarea>` has no `value` attribute, write it as the content or bind it with `value={::name}`            | `value` on a `<textarea>`.                              |

## Bindings on elements

| Message                                                                                                           | Cause                                                                                                                                                                                                             |
|-------------------------------------------------------------------------------------------------------------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| a bound `value` can't be on a `<textarea>` with content because the binding already sets it                       | Both a binding and content.                                                                                                                                                                                       |
| binding `group={...}` needs a `value` attribute, which is what the group holds when this one is checked           | A radio or checkbox without `value`.                                                                                                                                                                              |
| binding `name={...}` isn't possible because only `value`, `valueAsNumber`, `checked`, `group`, `open` are bound   | Another attribute is bound.                                                                                                                                                                                       |
| binding `name={...}` isn't possible on `<tag>` because only text inputs, `<textarea>` and `<select>` bind `value` | The other bindings give their own reason, like only checkboxes bind `checked`, only radios and checkboxes bind `group`, only inputs of type number and range bind `valueAsNumber`, only `<details>` binds `open`. |

## Head

| Message                                                                                                                                                                                                                          | Cause                                        |
|----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|----------------------------------------------|
| `{*...}` isn't possible in `<head>`, whose elements only take attributes                                                                                                                                                         | A spread on a head element.                  |
| a `<tag>` that changes isn't possible here yet because the browser finds the server element by its content, only `<title>`, `<meta>` with a `name`, `property` or `http-equiv` and the canonical `<link>` can hold Kotlin values | Another head element holds Kotlin values.    |
| `@await` isn't possible in `<head>`, put the `<head>` in a component inside the `@await`                                                                                                                                         | An `@await` is inside.                       |
| `<base>` goes in `resources/index.html` because the browser reads it before the rest of the head                                                                                                                                 | A `<base>` in a component.                   |
| `<head>` goes at the top level of the markup, outside every element and block, put a condition inside it                                                                                                                         | `<head>` is nested.                          |
| `<head>` only holds `<title>`, `<meta>`, `<link>`, `<script>`, `<style>`, `@if`, `@when`, `@for` and `@val`                                                                                                                      | Something else is inside.                    |
| `<head>` takes no attribute                                                                                                                                                                                                      | An attribute on `<head>`.                    |
| `<meta charset>` goes in `resources/index.html` because the browser reads it before the rest of the head                                                                                                                         | A charset in a component.                    |
| `name` has to be constant in `<head>` because it tells which elements replace one another                                                                                                                                        | A computed `name`, `property` or the like.   |
| `name` isn't possible in `<head>`, whose elements only take attributes                                                                                                                                                           | An event or a directive on a head element.   |
| `<tag>` isn't possible in `<head>`, which holds `<title>`, `<meta>`, `<link>`, `<script>`, `<style>`                                                                                                                             | Another element is inside.                   |
| `<tag>` only holds text in `<head>`                                                                                                                                                                                              | An element or a block inside a head element. |

## Style block

| Message                                                                                                                     | Cause                                                                                                        |
|-----------------------------------------------------------------------------------------------------------------------------|--------------------------------------------------------------------------------------------------------------|
| a `{` of the style block is never closed                                                                                    | A rule has no `}`.                                                                                           |
| a rule of the style block has no selector                                                                                   | `{ ... }` alone.                                                                                             |
| a runtime value of the style block is set on the elements of its component, and this one writes no element for it to sit on | A runtime value in a component made of other components only.                                                |
| a string of the style block is never closed                                                                                 | A quote has no end.                                                                                          |
| expected a rule, a declaration must sit inside a rule and read `property: value`                                            | A declaration outside a rule, or without `:`.                                                                |
| `:global(name)` can't follow another selector without a space because an element name only comes first                      | `.card:global(div)` in a selector.                                                                           |
| only a `const val` can go in a CSS string because `var()` isn't read there                                                  | A runtime value in quotes.                                                                                   |
| only a `const val` can go in a selector, an at-rule or a property name because custom properties don't work there           | A runtime value in those places.                                                                             |
| only a `const val` can go in `@name` because its descriptors don't read custom properties                                   | A runtime value in the descriptors of `@font-face`, `@property`, `@counter-style` or `@font-palette-values`. |
| only a `const val` can go in `<style global>` because it styles the whole page                                              | A runtime value in a global block.                                                                           |
| stray `}` in the style block                                                                                                | A `}` closes nothing.                                                                                        |

## Static rendering

The page is rendered on the JVM, which has no browser.

| Message                                                                                                                              | Cause                             |
|--------------------------------------------------------------------------------------------------------------------------------------|-----------------------------------|
| a prop that uses the browser API `name` isn't possible yet because static rendering has no browser types                             | A prop type or default uses one.  |
| a star import of a browser package isn't possible because the compiler can't tell which names it brings                              | Like `import web.html.*`.         |
| this isn't possible during static rendering because it needs the browser API `name`, use it in `mount`, `effect` or an event handler | The markup reads a browser value. |

## Warnings

| Name                 | Message                                                                                                                                         | Cause                                                                                                                 |
|----------------------|-------------------------------------------------------------------------------------------------------------------------------------------------|-----------------------------------------------------------------------------------------------------------------------|
| `braces-in-value`    | `{3}` is the Kotlin value `3`, not text: write the whole value as a Kotlin string to keep its braces                                            | A regex quantifier in an attribute, `pattern="\d{3}"`, which would become `\d3`.                                      |
| `computed-once`      | `name` is computed once and doesn't follow `other`, write `val name by derived { ... }`                                                         | A plain `val` reads a reactive value.                                                                                 |
| `effect-reads-later` | `name` is only read in a callback that runs later, so the effect doesn't run again when it changes, read it in the effect: `val current = name` | An [effect](/docs/components/state#effects) doesn't follow what a callback reads.                                     |
| `new-unique-id`      | `uniqueId()` gives a new id each time the markup reads it, call it in the script or in an `@val`                                                | An expression of the markup calls [`uniqueId`](/docs/components/markup#unique-ids), like `<Field id={uniqueId()} />`. |
| `new-unique-id`      | `uniqueId()` gives a new id each time this `derived` is computed, call it in the script or in an `@val`                                         | `val id by derived { uniqueId() }`.                                                                                   |
| `unknown-event`      | `onname` only runs for a custom event, because browsers send none called `name`                                                                 | Likely a typo. With `, write onclick` when the name is `onClick`.                                                     |
| `unknown-warning`    | no warning is called `name`                                                                                                                     | A typo in a `@Suppress`.                                                                                              |
| `unused-declaration` | `name` is never used                                                                                                                            | A declaration of the script nothing reads.                                                                            |
| `unused-prop`        | the prop `name` is never used                                                                                                                   | Nothing reads the prop.                                                                                               |
| `unused-selector`    | the selector `selector` matches no element of this component, `:global(...)` or a `<style global>` block reaches the elements it doesn't write  | The selector of a [style block](/docs/components/styles) never applies, `:root`, `html` and `body` included.          |
| `unwritten-state`    | `name` is never assigned or bound, so it never changes and a `val` without `state` is enough                                                    | A `var` by `state` nothing writes.                                                                                    |

A warning that the name of a prop, a `val`, a `var` or a `fun` is never used reads the whole text of the file, so a name
in a comment or a string counts, and
a destructuring or an `operator fun` is never reported.

### Silencing a warning

Each warning ends with its name, `[click-without-keyboard]`. `@Suppress` silences it in the element, the component or
the block that follows, with all it
holds, or in the prop or the statement of the script that follows:

```lithe
<script kotlin>
	@Suppress("unused-prop") prop val version: Int
</script>

<!-- The keyboard selects it with Ctrl+A. -->
@Suppress("click-without-keyboard")
<p onclick { selectAll() }>{text}</p>
```

For a whole file, `@file:Suppress("unused-prop", "click-without-keyboard")` goes at its top, in the markup or in the
script. There it takes the warnings of
Kotlin too, `@file:Suppress("DEPRECATION")`.

For a whole project, a Gradle build names them once:

```kotlin build.gradle.kts
lithe {
	suppress("unused-prop", "click-without-keyboard")
}
```

Editors take them from the last build. A site without Gradle, or a few folders only, takes an `.editorconfig`:

```ini .editorconfig
[src/legacy/**.lithe]
lithe_suppress = unused-prop, click-without-keyboard
```

An editor also offers to silence a warning where it is, among its quick fixes.

### Accessibility

What a screen reader or the keyboard can't use. Only the cases the compiler is sure of are reported, and a value
computed while the page runs never is.

| Name                     | Message                                                                                                                                                           | Cause                                                                                                            |
|--------------------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------|------------------------------------------------------------------------------------------------------------------|
| `click-without-keyboard` | `<a>` without `href` can't be reached with the keyboard, so its `onclick` needs a mouse, use a `<button>` or give it an `href`                                    | A link used as a button.                                                                                         |
| `click-without-keyboard` | `<tag onclick>` can't be used with the keyboard, use a `<button>`, or add `role`, `tabindex="0"` and `onkeydown`                                                  | A click on a `<div>`, `<span>`, `<p>`, `<li>`, `<section>`, `<article>` or `<img>` that the keyboard can't make. |
| `field-without-label`    | `<tag>` has no label, so screen readers don't say what it is for, wrap it in a `<label>` or write `aria-label="..."`                                              | An `<input>`, `<select>` or `<textarea>` inside an element, with no `<label>` around it, `id` or `aria-label`.   |
| `field-without-label`    | `<tag>` has no label, and a `placeholder` isn't one because it goes away once something is typed, wrap it in a `<label>` or write `aria-label="..."`              | The same field with a `placeholder`.                                                                             |
| `hidden-but-focusable`   | `aria-hidden="true"` hides this from screen readers while the keyboard still reaches it, so focus lands on nothing, remove `aria-hidden` or write `tabindex="-1"` | A hidden button, link, field or element with a `tabindex`.                                                       |
| `iframe-without-title`   | `<iframe>` without `title` is announced as a frame with no name, write `title="..."` to say what it shows                                                         | The frame has no `title` or `aria-label`.                                                                        |
| `image-without-alt`      | `<img>` without `alt` says nothing to screen readers and search engines, `alt=""` marks a decorative image                                                        | The image has no `alt`.                                                                                          |
| `nothing-to-read`        | `<button>` has nothing to read, so screen readers only say "button", write text in it or `aria-label="..."`                                                       | A button that only holds an icon.                                                                                |
| `nothing-to-read`        | `<a>` has nothing to read, so screen readers only say "link" or spell its address, write text in it or `aria-label="..."`                                         | A link that only holds an icon, or an image with `alt=""`.                                                       |
| `nothing-to-read`        | `<h2>` has nothing to read, so screen readers announce an empty heading, write text in it or remove it                                                            | A heading without content.                                                                                       |
| `positive-tabindex`      | `tabindex="3"` puts this before every element without one in the keyboard order, write `tabindex="0"` to follow the order of the page                             | A `tabindex` above 0.                                                                                            |
| `skipped-heading`        | `<h3>` after `<h1>` skips a level, so screen reader users look for a section that isn't there, write `<h2>`                                                       | Two headings of the same list, with no component or block between them.                                          |
| `unknown-aria-attribute` | `aria-name` isn't an ARIA attribute, so screen readers ignore it, write `aria-other`                                                                              | A typo, like `aria-labeledby`. Nothing is suggested when no attribute is close.                                  |
| `unknown-role`           | `role="name"` isn't a WAI-ARIA role, so screen readers ignore it, write one such as `button` or remove it                                                         | A `role` with no word that names a role.                                                                         |
