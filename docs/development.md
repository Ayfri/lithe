# Development

Every command goes through the toolchain wrapper at the project root (`./kotlin` on Linux and macOS, `.\kotlin.bat` on Windows). The first run downloads the
toolchain and a JDK into the user cache. `kotlin.module-template.yaml` sets the Kotlin version of every module.

| Command                                   | Effect                                  |
|-------------------------------------------|-----------------------------------------|
| `./kotlin build`                          | Compile every module.                   |
| `./kotlin test`                           | Run the tests of every module, the [end to end tests](#end-to-end-tests) included. |
| `./kotlin test -m runtime`                | Run the tests of one module.            |
| `./kotlin test -m runtime -p jvm`         | Run the tests of one module on one platform. |
| `./kotlin run -m cli -- examples/todo`    | Build the static site of an app, see [Static sites](#static-sites). |
| `./kotlin build -m hello -v release`      | Link the `hello` example, see [Browser target](runtime.md#browser-target). |
| `./kotlin run -m devserver -- --module examples/hello` | Serve `hello` with live reload, see [Dev server](dev-server.md). |
| `./kotlin show modules`                   | List the modules.                       |
| `./kotlin show dependencies --module=runtime` | Print the resolved dependency graph. |

Build outputs go to `build/` at the project root.

## Static sites

An app that renders to a static site is a `kmp/lib` module with the `jvm` and `js` platforms that depends on `runtime`, with:

- `src/App.lithe`, the root component of the page, without required props. Other `.lithe` and `.kt` files sit anywhere under `src/`.
- `resources/index.html`, the page. `{{lithe.app}}` is replaced by the rendered app, and its parent element needs `id="app"`.

```html
<main id="app">{{lithe.app}}</main>
```

`./kotlin run -m cli -- <module dir>` writes the site to `build/lithe/<module>/dist`:

| File         | Content                                                                    |
|--------------|----------------------------------------------------------------------------|
| `index.html` | The page with the app rendered at build time, and the links of the two files below. |
| `app.css`    | The scoped styles of every component, only when a component has a style block. |
| `app.mjs`    | The client, which hydrates the page. Linked with dead code removal, not minified. |

The other files of `resources/` are copied next to them. The libraries and the Compose compiler plugin come from the toolchain cache, so the module is built
once with `./kotlin build -m <module>` before the first site build. The build compiles every `.lithe` file of the module and of the modules it depends on to
Kotlin, in `build/lithe/<module>/generated`.

## End to end tests

The `e2e` module builds each example of `examples/features/` and `examples/todo`, compares the page and the stylesheet with `e2e/goldens/`, and drives the
page in a headless Chrome:

- The page hydrates without changing the server DOM: the server nodes stay in the page, with the same text and attributes.
- The interactions of each feature update the page, and the page reports no error.
- A component without style generates no stylesheet.

The tests are skipped when no Chrome is found, `CHROME` sets its path. A missing golden is written and fails its test, so it gets reviewed; with
`UPDATE_GOLDENS` set, every golden is rewritten. Each run writes the build time, the file sizes and the time from the end of parsing to a hydrated page of
every example to `build/lithe/e2e-metrics.md`.

Building the examples takes several minutes, `./kotlin test -m e2e --include-classes='*FlowTest'` runs one of them.

## Tests on Kotlin/JS

The toolchain compiles and links JS test sources, but has no JS test runner: `./kotlin test` runs common tests on the JVM only. Code under `src@js/` is
verified by the end to end tests.
