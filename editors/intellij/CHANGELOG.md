# Changelog

## [Unreleased]

## [0.1.0]

### Added

- Errors, completion, hover, definitions, rename, inlay hints, quick fixes, code lenses, structure view and folding for `.lithe` files, from the Lithe language server.
- Syntax highlighting of the markup, the `<script kotlin>` block and the styles.
- Colors of their own for a component in a tag and for the uses of what the page follows, which get a background, in **Settings | Editor | Color Scheme | Lithe**.
- **Tools | Run Lithe Dev Server** serves the module of the open file in the Run window, where the address of the server and the files of the build errors are links. It is there for a project of the Kotlin toolchain that lists the dev server, such as the repository of Lithe.
- Live templates for what a component writes (`prop`, `state`, `derived`, `effect`, `mount`, `script`, `style`) and for the blocks (`@if`, `@for`, `@when`, `@await`, `@try`, `@fun`).
- The Kotlin analysis of the IDE on the Kotlin of a script and of the markup, in a Gradle project as well as in a module of the Kotlin toolchain: go to declaration, one hover page with the declaration Kotlin resolves and what Lithe tells about it, the inferred types of `derived`, `state` and the values of `@if`, `@when` and `@await` as inlay hints, the Kotlin errors, and the generated Kotlin the lenses open, analyzed in the module of the file. In a module of the Kotlin toolchain, the components are declared to the Kotlin plugin, so their imports and calls resolve.
- A settings page, **Settings | Languages & Frameworks | Lithe**, for the JDK and the jar of the language server, which the status bar item of the server links to.
- **New | Lithe Component** creates a component file from a template, and checks that its name starts with an uppercase letter.
- Errors of the plugin can be reported from the IDE, which opens a GitHub issue filled in with the error.
- An icon for `.lithe` files, a file type of their own that the IDE and the Marketplace recognize.
