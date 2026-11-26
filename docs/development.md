# Development

Every command goes through the toolchain wrapper at the project root (`./kotlin` on Linux and macOS, `.\kotlin.bat` on Windows). The first run downloads the
toolchain and a JDK into the user cache.

| Command                                   | Effect                                  |
|-------------------------------------------|-----------------------------------------|
| `./kotlin build`                          | Compile every module.                   |
| `./kotlin test`                           | Run the tests of every module.          |
| `./kotlin test -m runtime`                | Run the tests of one module.            |
| `./kotlin test -m runtime -p jvm`         | Run the tests of one module on one platform. |
| `./kotlin build -m hello -v release`      | Link the `hello` example, see [Browser target](runtime.md#browser-target). |
| `./kotlin run -m devserver -- --module examples/hello` | Serve `hello` with live reload, see [Dev server](dev-server.md). |
| `./kotlin show modules`                   | List the modules.                       |
| `./kotlin show dependencies --module=runtime` | Print the resolved dependency graph. |

Build outputs go to `build/` at the project root.

## Tests on Kotlin/JS

The toolchain compiles and links JS test sources, but has no JS test runner: `./kotlin test` runs common tests on the JVM only. Code under `src@js/` is
verified by compiling it and by running the examples in a browser.
