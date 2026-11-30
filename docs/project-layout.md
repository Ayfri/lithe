# Project layout

The project is built with the Kotlin toolchain: `project.yaml` lists the modules, each module has a `module.yaml`. Sources are in `src/`, tests in `test/`, and
platform-specific code in `src@jvm/` or `src@js/`. `kotlin.module-template.yaml` holds the settings every module applies.

| Module           | Product              | Content                                                                    |
|------------------|----------------------|----------------------------------------------------------------------------|
| `runtime`        | Multiplatform library (JVM + JS) | What generated components call: reactive state, the node API, bindings and effects, `renderToString` on the JVM and `hydrate` on JS. Exposes `kotlin-browser` on JS. |
| `runtime-compose` | Multiplatform library (JVM + JS) | Mounts compositions and components inside each other, for sites that use Compose HTML. Its code is JS only. |
| `kobweb`         | Multiplatform library (JS) | What a Kobweb site adds: `LithePage`, the settings `ctx.lithe { }` changes and `apiData`. |
| `gradle-plugin`  | JVM library          | The Gradle plugin `io.github.ayfri.lithe`, which compiles the `.lithe` files of `jsMain` and writes the pages and composables of a Kobweb site. |
| `compiler`       | JVM library          | Parses and checks `.lithe` files, compiles them to Kotlin and CSS and analyzes the markup for editors, dependency-free. |
| `workspace`      | JVM library          | Reads a module, the modules it depends on, and what each compiles its components with. |
| `builder`        | JVM library          | Compiles modules in process with the Kotlin Build Tools API and builds static sites. |
| `cli`            | JVM app              | Builds the static site of an app module.                                   |
| `devserver`      | JVM app              | Serves an app during development, rebuilds it and pushes reload events to the browser. |
| `lsp`            | JVM app              | The language server of `.lithe` files, see [Editors](editors.md).          |
| `e2e`            | JVM library          | Builds the examples and checks their output in a headless Chrome.           |
| `examples/features/*` | Multiplatform libraries | One app per feature: markup, state, shared state, bindings, events, control flow, blocks, templates, await, components, effects, styles, SVG, dynamic tags, head and Compose interop. |
| `examples/tasks` | Multiplatform library | A complete task app: lists, due dates, priorities, search, sorting, manual order, undo, light and dark themes, and storage in the browser. |
| `examples/todo`  | Multiplatform library | One page that combines the features, which the [client size](benchmarks.md#client-size) and comparisons measure. |
| `examples/hello` | Kotlin/JS app        | A counter hydrating HTML pre-rendered by `renderToString`, written in Kotlin without `.lithe`. |

`editors/vscode` is the VS Code extension, and `benchmarks/harness` the scripts that measure the [benchmarks](benchmarks.md) and draw their charts: both are
TypeScript projects run with Bun that are no module of the toolchain. `examples/kobweb` is a [Kobweb](runtime.md#kobweb) site with pages written in Lithe:
a Gradle project of its own, which takes Lithe and its Gradle plugin from the local Maven repository.

## Versions

The toolchain version is pinned in the `kotlin` and `kotlin.bat` wrappers and provides the JDK used for the build, so nothing else needs to be installed. The
Kotlin version is set in `kotlin.module-template.yaml`.
