# Project layout

The project is built with the Kotlin toolchain: `project.yaml` lists the modules, each module has a `module.yaml`. Sources are in `src/`, tests in `test/`, and
platform-specific code in `src@jvm/` or `src@js/`.

| Module           | Product              | Content                                                                    |
|------------------|----------------------|----------------------------------------------------------------------------|
| `runtime`        | Multiplatform library (JVM + JS) | The node API (`Element`, `Text`, `StaticHtml`), `renderToString` on the JVM and `hydrate` on JS. Exposes the Compose runtime. |
| `compiler`       | JVM library          | Parses and checks `.lithe` files into a syntax tree, dependency-free. The Kotlin emitter comes later. |
| `devserver`      | JVM app              | Serves an app during development, rebuilds it through the toolchain and pushes reload events to the browser. |
| `examples/hello` | Kotlin/JS app        | A counter hydrating HTML pre-rendered by `renderToString`.                 |

## Versions

The toolchain version is pinned in the `kotlin` and `kotlin.bat` wrappers. It provides Kotlin, the Compose runtime and the JDK used for the build, so nothing
else needs to be installed.
