# Editors

The `lsp` module is the language server of `.lithe` files. It speaks the
[Language Server Protocol](https://microsoft.github.io/language-server-protocol/) over stdio, so VS Code, IntelliJ IDEA and other editors with an LSP client
run the same server.

## Features

| Feature | What it covers |
|---------|----------------|
| Errors and warnings | The ones of the Lithe compiler that a build prints, for every open component, as you type. A change to one component updates the files that use it. |
| Completion after `<` | The components, adding the import of one that isn't in scope, the HTML elements, local markup, and the end tag of the element still open. |
| Completion in a tag | The props of a component and, when it has a [rest prop](syntax.md#rest-prop), the attributes and events its element takes. The attributes, events and directives of an HTML element. |
| Completion after `@` | The blocks, as snippets, and the local markup `@name()` renders. |
| Go to definition | A component tag, a prop given to a component, and `@name`. |
| Hover | The signature of a component, the declaration of a prop, the type of an event. |
| Highlighting | Semantic tokens for components, blocks and the Kotlin of the script and the markup. HTML tags and attributes keep the colors of the editor's grammar. |

## Limits

- Kotlin code isn't checked, completed or navigated: its errors come from a build, see [Compiler errors](development.md#compiler-errors). Handing it to
  [kotlin-lsp](https://github.com/Kotlin/kotlin-lsp) isn't possible because kotlin-lsp imports Gradle and Maven projects, not Kotlin toolchain ones.
- Rename, find usages, formatting and signature help aren't supported.
- Only files on disk are served. A file belongs to the nearest folder with a `module.yaml`, which gives it the components of that module and of the modules
  it depends on. A file outside any module is read on its own.
- Every change reads the sources of those modules again, so answers get slower as a project grows.

On the `components` example (7 components, 111 lines), with a Ryzen 5 3600 and Java 25, medians over 30 warm requests, in two runs:

| Request             | Time   |
|---------------------|--------|
| Errors after a change | 41 ms  |
| Completion          | 1.6 ms |
| Highlighting        | 1.2 ms |

A server that starts answers its first request after about 250 ms, and takes about 270 ms to report the errors of the first file.

## Build the server

```shell
./kotlin package -m lsp -f executable-jar
```

The jar is `build/tasks/_lsp_executableJarJvm/lsp-jvm-executable.jar` and runs on Java 17 or newer. Give an editor a copy of it, so building the repository
never touches the jar of a running server. The jar in `build/tasks/_lsp_jarJvm` holds the classes of the server without the libraries they need, and stops
with `NoClassDefFoundError`.

## VS Code

The extension in `editors/vscode` starts the server and declares the `.lithe` language. It builds with [Bun](https://bun.com):

```shell
cd editors/vscode
bun install
bun run server   # packages the server and copies it into the extension
bun run build
```

Then run `Developer: Install Extension from Location...` from the command palette and pick `editors/vscode`.

| Setting            | Effect                                                                                  |
|--------------------|-----------------------------------------------------------------------------------------|
| `lithe.javaHome`   | The JDK that runs the server. Empty uses `JAVA_HOME`, then `java` from the `PATH`.        |
| `lithe.server.jar` | Another server jar than the one in the extension.                                        |

Its grammar colors the markup, and the Kotlin of the `<script kotlin>` block and of the `{...}` values when an installed extension provides a Kotlin
grammar.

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

The colors come from the grammar of the VS Code extension: add the `editors/vscode` folder in **Settings | Editor | TextMate Bundles**. `*.lithe` must
not be a pattern of the HTML file type (**Settings | Editor | File Types**), because IntelliJ IDEA then reads a component as HTML and reports its
components, `{...}` values and `@` blocks as errors.
