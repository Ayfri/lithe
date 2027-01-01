# Changelog

## 0.1.2

### Added

- The components of a Ktor server, in `commonMain`, are found like those of a site.
- A binding and a handler of its event can share an element without an error.

### Changed

- The errors are those of Lithe 0.1.2: a table part outside its table, a ruby text or an option group inside another, a prop whose default reads itself or a later prop, a script of the markup that holds `<!--` then `<script`, a style string that is never closed, and a runtime value of the style block in a component that writes no element.
- A regex quantifier in an attribute value gets a warning, since its braces are read as Kotlin.

### Fixed

- A long string, such as a data URI or an SVG path, a long comment or a long script no longer makes the language server fail.
- A variable called `it` can be bound, and the default of a `@fun` parameter can read the parameters before it.

## 0.1.0

First release: the language server of `.lithe` files with errors, completion, hover, definitions, rename, inlay hints, quick fixes, code lenses, outline, folding
and color swatches, and the grammar of the markup, the `<script kotlin>` block and the styles.
