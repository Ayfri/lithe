# Project layout

The project is built with the Kotlin toolchain: `project.yaml` lists the modules, each module has a `module.yaml`. Sources are in `src/`, tests in `test/`, and
platform-specific code in `src@jvm/` or `src@js/`. `kotlin.module-template.yaml` holds the settings every module applies.

| Module           | Product              | Content                                                                    |
|------------------|----------------------|----------------------------------------------------------------------------|
| `runtime`        | Multiplatform library (JVM + JS) | What generated components call: reactive state, the node API, bindings and effects, `renderToString` on the JVM and `hydrate` on JS. Exposes `kotlin-browser` on JS. |
| `runtime-compose` | Multiplatform library (JVM + JS) | Mounts compositions and components inside each other, for sites that use Compose HTML. Its code is JS only. |
| `compiler`       | JVM library          | Parses and checks `.lithe` files and compiles them to Kotlin and CSS, dependency-free. |
| `builder`        | JVM library          | Compiles modules in process with the Kotlin Build Tools API and builds static sites. |
| `cli`            | JVM app              | Builds the static site of an app module.                                   |
| `devserver`      | JVM app              | Serves an app during development, rebuilds it and pushes reload events to the browser. |
| `e2e`            | JVM library          | Builds the examples and checks their output in a headless Chrome.           |
| `examples/features/*` | Multiplatform libraries | One app per feature: markup, state, shared state, bindings, events, control flow, blocks, templates, await, components, effects, styles, SVG, dynamic tags, head and Compose interop. |
| `examples/todo`  | Multiplatform library | An app that combines the features.                                        |
| `examples/hello` | Kotlin/JS app        | A counter hydrating HTML pre-rendered by `renderToString`, written in Kotlin without `.lithe`. |

## Versions

The toolchain version is pinned in the `kotlin` and `kotlin.bat` wrappers and provides the JDK used for the build, so nothing else needs to be installed. The
Kotlin version is set in `kotlin.module-template.yaml`.
