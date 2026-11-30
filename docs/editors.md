# Editors

The `lsp` module is the language server of `.lithe` files. It speaks the
[Language Server Protocol](https://microsoft.github.io/language-server-protocol/) over stdio, so VS Code, IntelliJ IDEA and other editors with an LSP client
run the same server.

## Features

| Feature | What it covers |
|---------|----------------|
| Errors and warnings | The ones of the Lithe compiler that a build prints, as you type. An editor that asks for the diagnostics of the workspace, such as VS Code, gets those of every `.lithe` file, the others those of the open files. |
| Completion | Components (adding their import), HTML elements, local markup, end tags, and the blocks `<script kotlin>`, `<style>`, `<style global>` and `<page />` after `<`. Props, rest attributes, attributes, events, directives and the options of `<page />` in a tag. Blocks after `@`. The names in scope in Kotlin, including the `${...}` of a style block, and the members of a value whose type the file tells. Class names, properties, at-rules and pseudo-classes in a style block. Import paths. |
| Hover | Components, props and declarations with their documentation comment and how often they are used. HTML, CSS and events, with their [Baseline](https://web.dev/baseline) status, flagging what is newer than Lithe's browser target. What `<script kotlin>`, a top-level `<style>`, `<style global>`, `<page />` and its options are for Lithe. The Kotlin standard library and browser APIs, see [Documentation](#documentation). |
| Inlay hints | The type of `state(...)` literals and of page values such as `window.innerWidth()`. The type of the `it` or parameter of a listener, `@mount` or `window.onkeydown { }`. What a multi-line `derived` or `effect` block follows. The parameter names of literal arguments. What a long element or block closes. |
| Signature help | The parameters of `@fun`s and script functions while a call is written. |
| Rename | Components (with their file), props, script and markup declarations and the classes of a style block, in every file that names them. See [Rename](#rename). |
| Navigation | Definition, declaration, references, highlights of the uses in the file, and editing a start and end tag together (VS Code). |
| Highlighting | Semantic tokens for components, blocks and the Kotlin of the script, the markup and the style values. HTML tags and attributes keep the colors of the editor's grammar. |
| Quick fixes | See [Quick fixes](#quick-fixes). |
| Structure view | The script with its top-level declarations, the tree of the markup and the rules of the style blocks, which breadcrumbs use too. |
| Folding | Elements, blocks, comments, imports, the Kotlin blocks of the script and style rules, the closing line staying visible. |
| Expand selection | From the word to the file, through strings, brackets, tag contents, elements and blocks. |
| Colors | A swatch next to each color of a style block or a `style` attribute, and a color picker where the editor has one for servers. See [Limits](#limits). |
| Code lenses | How often the component, its props and the declarations of its script are used, and links to [the generated code](#generated-code). |

## Quick fixes

| Warning or name | Fix |
|-----------------|-----|
| A declaration or a prop nothing uses | Removes it with its documentation comment. A prop a parent passes stays. |
| A `state` nothing writes | Makes it a plain `val`. |
| A value computed once | Reads it `by derived { }`. |
| A misspelled event, such as `@onClick` | Writes the event it looks like. |
| An `<img>` without `alt` | Adds `alt=""`, which marks a decorative image. |
| A selector that matches nothing | Removes it, or wraps it in `:global(...)`. |
| A component, or a top-level declaration of a `.kt` file, that isn't imported | Adds its import. |

A fix of a declaration isn't offered when another one shares its line, such as `val a = 1; val b = 2`.

## Generated code

The lenses at the top of a component open the Kotlin it compiles to for the browser and for static rendering, and its CSS, with the options its module
builds with. The files are written to the `lithe/generated` folder of the temporary folder of the system, as they are when the lens is clicked. In the CSS,
a `const val` shows as `${NAME}` because the Kotlin compiler inlines it, and the rules are indented for reading.

## Documentation

Hovers and completion read the documentation a JetBrains IDE ships, from its installation:

- the MDN pages of HTML, SVG, CSS, DOM events and browser APIs (CC-BY-SA 2.5, Mozilla),
- the sources of the Kotlin standard library, for its KDoc.

The server finds the IDE that started it. Another editor gives the folder of an installation in the `ideHome` initialization option. Without an IDE, like in
VS Code, the server reads the sources of the newest standard library a build downloaded: from the cache of the Kotlin toolchain on Windows, the local Maven
repository or the cache of Gradle. HTML then links to MDN. The server logs where it reads from when it starts.

A member such as `name.isBlank()` is looked up on the type of the value when the file tells it: a written type, a literal, a global of the page, or the `it`
of a listener. Otherwise the hover shows the extensions of the most common types, and nothing for a name the build declares itself. After the `.` of such a
value, completion lists what the standard library gives its type, its supertypes and any value, without what is deprecated, and nothing when the file
doesn't tell the type. Kotlin types are only known to the Kotlin compiler.

## Kotlin in a Gradle project

In a Gradle project that compiles its `.lithe` files with the [Gradle plugin](runtime.md#kobweb), VS Code asks the Kotlin language server it has about
the Kotlin of a `.lithe` file: the [Kotlin extension of JetBrains](https://github.com/Kotlin/kotlin-lsp), which imports the Gradle project. The request
`lithe/kotlinPosition` of the Lithe server gives the place of a script or an expression in the Kotlin the file compiles to, in the file the plugin writes
under `build/generated/lithe/kotlin`, which it writes again with the text of the editor when that differs. The extension then shows:

- The hover of Kotlin after the one of Lithe, with the type of what is under the cursor.
- The definition Kotlin finds, when Lithe finds none.
- The type Kotlin infers for a `val ... by derived { }` or a `var ... by state(...)` that Lithe gives no hint for, as an inlay hint, read from the hover.

A file of a module of the toolchain gets none of it, since the generated Kotlin of a toolchain build is in no source set a Kotlin server reads.

## Rename

A rename is refused when the new name isn't an identifier, when it would change what another name stands for, and for what Lithe doesn't see whole: a
declaration of a `.kt` file, a library import without `as`, a global style class, or a class whose name also appears in a Kotlin string. Renaming a component
renames its file, which needs an editor that supports file operations in edits.

## Limits

- Kotlin code isn't checked by the server: its errors come from a build, see [Compiler errors](development.md#compiler-errors). Handing it to
  [kotlin-lsp](https://github.com/Kotlin/kotlin-lsp) in a project of the Kotlin toolchain isn't possible because kotlin-lsp imports Gradle and Maven
  projects only, see [Kotlin in a Gradle project](#kotlin-in-a-gradle-project) for those. Its diagnostics and completion aren't brought into `.lithe` files
  yet: their ranges are the ones of the generated file.
- Members of values whose type the file doesn't tell aren't completed, and navigation doesn't reach members, because that needs the types of the Kotlin
  compiler. The members of the declarations of the build aren't completed either, only the ones of the standard library.
- Formatting, refactorings other than rename, workspace symbols and call hierarchies aren't supported.
- `lab()`, `lch()`, `color()` and the colors computed from a variable or another color get no swatch of their own.
- IntelliJ IDEA paints the swatches but opens no color picker, because its client never asks a server how to write a color.
- IntelliJ IDEA doesn't ask for lenses again when another file changes, so a count there can be old until its file changes. A click on a count opens the
  next use, one per click. VS Code lists them all.
- Only files on disk are served. A file belongs to the nearest folder with a `module.yaml`, which gives it the components of that module and of the modules
  it depends on, or with a `build.gradle.kts`, whose `src/jsMain/kotlin` holds the `.lithe` files, without the projects it depends on. A file outside any
  module is read on its own.
- A change reads the modules that hold the changed file again, so answers get slower as those modules grow.
- Reading on after a message without a valid `Content-Length` isn't possible, because the next message can't be found: the server stops and the editor starts
  it again.

The first request after a change reads the changed module again: the errors, or a completion that arrives before them.
[Benchmarks](benchmarks.md#language-server) has the time an editor waits for each answer, and for the server to start.

## Build the server

```shell
./kotlin package -m lsp -f executable-jar
```

The jar is `build/tasks/_lsp_executableJarJvm/lsp-jvm-executable.jar` and runs on Java 17 or newer. Give an editor a copy of it: a server reads its jar as it
runs, so writing over the jar of a running server crashes it. The jar in `build/tasks/_lsp_jarJvm` holds the classes of the server without the libraries they
need, and stops with `NoClassDefFoundError`.

## VS Code

The extension in `editors/vscode` starts the server and declares the `.lithe` language. It builds with [Bun](https://bun.com):

```shell
cd editors/vscode
bun install
bun run server   # packages the server and copies it into the extension, once no server runs from it
bun run build
```

Then run `Developer: Install Extension from Location...` from the command palette and pick `editors/vscode`.

| Setting            | Effect                                                                                  |
|--------------------|-----------------------------------------------------------------------------------------|
| `lithe.javaHome`   | The JDK 17 or newer that runs the server. Empty uses the first of `JAVA_HOME`, `java` of the `PATH`, the JDK of the Java extension and the JDKs installed on the machine that is 17 or newer. |
| `lithe.server.jar` | Another server jar than the one in the extension.                                        |

The command `Lithe: Restart Language Server` stops the server and starts it again, reading these settings again, so a changed `lithe.javaHome` or a new server
jar applies without reloading the window. It also starts the server when none could start, for example once a JDK is installed. A jar built while the
server runs (`bun run server`) waits next to the other as `lithe-lsp.jar.new`, because Windows keeps a jar in use in place, and the restart installs it.

The jar is compiled for Java 17, which an older JDK can't load: it stops with `UnsupportedClassVersionError` before the server starts. So the extension checks
the version of each `java` it considers with `java -version`, skips the ones older than 17, and when none is left it says so and doesn't start the server.

Its grammar colors the markup, and the Kotlin of the `<script kotlin>` block, of the `{...}` values and of the `${...}` of a style block when an installed
extension provides a Kotlin grammar.

The uses of what the page follows, state, derived values and props, get a background. `lithe.reactiveBackground` in `workbench.colorCustomizations` changes
its color, `#2B2B2B` in dark themes.

## IntelliJ IDEA

IntelliJ IDEA 2026.3 connects to the server without a plugin. In **Settings | Languages & Frameworks | Language Servers**, add an LSP server
(see [Language servers](https://www.jetbrains.com/help/idea/language-servers.html)):

| Field              | Value                                    |
|--------------------|------------------------------------------|
| Name               | `Lithe`                                  |
| Executable path    | The `java` executable of a JDK, 17 or newer |
| Arguments          | `-jar "<path to a copy of the executable jar>" --stdio` |
| File name patterns | `*.lithe`                                |

The configuration belongs to the project, which has to be trusted. In this repository, the copy `bun run server` writes for VS Code,
`editors/vscode/server/lithe-lsp.jar`, serves IntelliJ IDEA too.

The grammar colors come from the VS Code extension: add the `editors/vscode` folder in **Settings | Editor | TextMate Bundles**. The IDE loads a bundle when
it starts, so after a change of the grammar, clear the checkbox of the bundle, apply, and select it again. `*.lithe` must not be a pattern of the HTML file
type (**Settings | Editor | File Types**), because IntelliJ IDEA then reads a component as HTML and reports its components, `{...}` values and `@` blocks as
errors.

IntelliJ IDEA paints the tokens of a server with the generic colors of the color scheme: components get the color of functions, and annotations the color of
keywords. A server can't use the colors of a plugin, such as the one of Compose calls, paint a background, which leaves reactive values without the one
they have in VS Code, or color the code of a hover beyond what the IDE's Kotlin lexer does.
