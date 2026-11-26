# Project layout

The project is built with the Kotlin toolchain: `project.yaml` lists the modules, each module has a `module.yaml`. Sources are in `src/`, tests in `test/`, and
platform-specific code in `src@jvm/` or `src@js/`.

| Module           | Product              | Content                                                                    |
|------------------|----------------------|----------------------------------------------------------------------------|
| `runtime`        | Multiplatform library (JVM + JS) | The node API, the JVM HTML writer and the JS DOM applier. Exposes the Compose runtime. |
| `compiler`       | JVM library          | Turns `.lithe` files into Kotlin sources.                                  |
| `examples/hello` | Kotlin/JS app        | A minimal browser app using `runtime`.                                     |

## Versions

The toolchain version is pinned in the `kotlin` and `kotlin.bat` wrappers. It provides Kotlin, the Compose runtime and the JDK used for the build, so nothing
else needs to be installed.
