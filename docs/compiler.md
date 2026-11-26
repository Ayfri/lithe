# Compiler

The `compiler` module reads a `.lithe` file and builds a syntax tree, or reports every error it finds. It is a dependency-free JVM library in the package
`io.github.ayfri.lithe.compiler`. Its main classpath holds the Kotlin standard library only: the runtime is a test dependency, used to check that the HTML the
compiler writes equals the HTML the runtime writes.

```kotlin
val result = parse(LitheSource("src/ui/Counter.lithe", text))
result.diagnostics.forEach(::println) // src/ui/Counter.lithe:3:12: message
val file: LitheFile = result.file
```

## Pipeline

1. **Source.** `LitheSource` normalizes the text: no BOM, `\r\n` and `\r` become `\n`, so line numbers match the file. Its `componentName` comes from the file
   name, its `packageName` from the folders after the first path segment (`src/ui/Counter.lithe` is `ui`), its `id` is the path with `/` separators.
2. **Parse.** `MarkupParser` is a hand-written recursive descent over the text. It has no token lexer, because the same character means different things in
   text, in a tag, in a quoted value and in raw text. It builds a sealed tree (`Node`, `Attribute`) where every element carries its `Span`.
3. **Analyze.** `Analyzer` reports what the parser leaves open and rewrites the few nodes where the browser would build another tree than the one composed.
4. **Whitespace.** `collapse` shrinks the whitespace of the markup like a browser renders it.

Kotlin fragments (`{expr}`, conditions, handlers, props) are cut out by one Kotlin-aware scanner that knows strings, string templates, char literals, nested
block comments and backtick identifiers, so a `}` inside a string never closes a fragment. A fragment keeps its source text and its span, so later phases can
map Kotlin errors back to the `.lithe` file.

## Errors

Every error is a `Diagnostic`, printed as `path:line:column: message`. Lines and columns start at 1, columns count UTF-16 units and a tab is one column. The
parser reports an error where it happens and goes on, so one run reports several errors, in source order. The only exception is a Kotlin fragment that never
closes (`{` without its `}`): the parse stops there, because nothing after it can be trusted.

## What the parser reads

- **Script.** `<script compose>` goes at the top level, once, with no other attribute. `import` lines come first, `prop val|var name: Type = default` ends at
  the first line end outside brackets and strings, and every other line is kept verbatim. `package` and `prop` inside a nested block are errors, and so is a
  default value that continues on the next line without parentheses.
- **Text.** `{` starts an expression. `@` starts a block when no identifier character comes before it and an identifier comes after (`mail@example.com` and
  `@ 5pm` are text). `}` closes a block only when the parser is directly in its content, anywhere else it is text. `<` followed by a letter starts a tag,
  anything else is text. Character references are the numbers (`&#38;`, `&#x26;`) and `amp lt gt quot apos nbsp copy reg hellip mdash ndash laquo raquo`:
  an unknown name (`&foo;`) is an error and a bare `&` is text. Attribute values decode them too.
- **Blocks.** `@if`, `@for` and `@await` accept whitespace before `(`. `@html(expr)` and `@name(args)` take none: `@header (note)` is the render
  `@header` followed by the text ` (note)`. `@else if` and `@else` are found past whitespace and newlines. In a `@for` header, the first part is the loop
  and `key = expr` is the only other part. `@raw { }` counts braces and nothing else. `@name { }` fills a children prop, it is only valid directly between the
  tags of a component, and `{ user -> ... }` there is the default children lambda. A lambda head is a name, names separated by commas, or a parenthesized
  list, without types.
- **Tags.** Elements are lowercase, components start with an uppercase letter. Attributes are bare names, `name="..."`, `name='...'`, `name=value`,
  `name={expr}`, `{name}`, `{*expr}`, `@this={}`, `@style={}`, `@@prop={}`, `@raw` and `@event={}`. `/>` closes any element. Void elements have no end
  tag. An end tag that matches an ancestor closes the elements still open in between, each one reported as never closed.
- **Attribute values.** `{expr}`, `$name` and `${a, b}` are the dynamic parts. `$` followed by anything else (`$5`) is text. `${...}` keeps every entry in
  the tree, dropping `null` and blank ones is the job of the code that is emitted.
- **Raw text.** The content of `<script>`, `<style>` and elements with `@raw` is never parsed. It ends at the first end tag with the same name, in any case.
  A top-level `<style>` and a top-level `<style global>` become style blocks, one of each. A nested `<style>` is a plain element.

## What the analyzer checks

- Props: duplicates, and a prop named like the change callback of a `prop var` (`onValueChange`).
- `@name` renders a prop, so `@ayfri` in the text `Twitter: @ayfri` is an error: write `{"@"}` or use `@raw`. Nothing declares `children` on its own, it
  is an explicit prop.
- Components: fills given twice, a fill with the name of an attribute, a default lambda mixed with other content, attribute names that are not Kotlin
  identifiers, and `{*spread}`, `@this`, `@style` and `@raw`, which need an element. A bare attribute is `true`.
- Elements: duplicate attributes, and `@@value` or `@@checked` combined with the event they already own (`@input`, `@change`).
- The file name: an uppercase identifier that is not one of `Text`, `Element`, `StaticHtml`, `Comment` and `RawElement`.
- The tree the browser parses back (see [Runtime](runtime.md#html-that-parses-back-to-the-same-tree)): nested `<a>`, `<button>` or `<form>`, a block
  element inside `<p>`, a `<li>`, `<dt>`, `<dd>`, `<option>` or heading the browser would close, `<tr>`, `<td>` and `<th>` outside their table parts, text or
  other elements directly in a table part, elements inside `<textarea>` or `<title>`, dynamic content inside `<noscript>`, `<template>`, `<svg>` or `<math>`.
  Rows directly inside a `<table>` get a `<tbody>`, like the browser builds one.
- `@html` is the only child of an element.
- `@@value` sits on a text input or a `<textarea>`, `@@checked` on a checkbox or radio, without the attribute or the event they own.

## Whitespace

Only ASCII whitespace counts, a no-break space stays. A run becomes one space. A whitespace-only text next to a block-level sibling is removed, and so is any
whitespace-only text between the children of a list, table or `<select>`. The edges of a block-level element, of the file, of the braces of a block and of a
component's content are trimmed, an inline parent keeps one space. Component tags count as inline. `<pre>` and `<textarea>` keep their content exactly except
the first newline after the start tag, which the HTML parser drops, and `<script>` and `<style>` are never touched.

## Static HTML

`isStatic()` tells whether an element prints the same HTML on every composition, and `toHtml()` writes it with the same bytes as the runtime's HTML writer:
`appendEscaped`, void elements, raw text for `script` and `style`, and the extra newline after `<pre>`, `<textarea>` and `<listing>`. A test composes a corpus
through the runtime and compares the two outputs.

## Limits

- Emitting Kotlin isn't possible yet because the emitter is not written: the front end produces the tree, nothing turns it into `@Composable` code.
- `<style>` blocks are kept as text, scoping and Kotlin values in CSS aren't possible yet because the style phase is not written.
- `@await` and `@head` are parsed and reported as errors, they aren't possible yet because the emitter does not support them before phase 2.
- `@@` on an element works for `value` and `checked` only, other properties and `@@value` on `<select>` aren't possible yet because the runtime has no
  binding for them.
- `@html` next to other content isn't possible, it replaces the whole content of its element.
- A component placed directly in a `<table>` must render its own `<tbody>`, `<thead>` or `<tfoot>`: the compiler reads one file at a time, so it can't
  check the rows a component renders.
- Dynamic SVG and MathML aren't possible yet because their elements need `createElementNS`.
- Build integration isn't possible yet because nothing calls the compiler from the toolchain.
