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
| `./kotlin run -m devserver -- --module examples/todo` | Serve `todo` with live reload, see [Dev server](dev-server.md). |
| `./kotlin run -m devserver -- --module examples/tasks` | Serve the task app. |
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

`./kotlin run -m cli -- <module dir>` writes the site to `build/lithe/<module>/dist`, a production build. Its options:

| Option             | Effect                                                                                              |
|--------------------|-----------------------------------------------------------------------------------------------------|
| `--source-maps`    | The errors of the Kotlin compiler point at the `.lithe` files, see [Compiler errors](#compiler-errors). |
| `--strip-comments` | The HTML comments of the components are left out of the page.                                       |

| File         | Content                                                                    |
|--------------|----------------------------------------------------------------------------|
| `index.html` | The page with the app rendered at build time, its [`<head>`](syntax.md#head) elements, which replace those of the template, and the links of the two files below. |
| `app.css`    | The scoped styles of every component, only when a component has a style block. |
| `app.mjs`    | The client, which hydrates the page. Linked with dead code removal and [minified](#minification). A [static page](#static-pages) has none. |

The other files of `resources/` are copied next to them. The libraries, and the Compose compiler plugin for a module that [uses Compose](runtime.md#compose),
come from the toolchain cache, so the module is built once with `./kotlin build -m <module>` before the first site build. The build compiles every `.lithe`
file of the module and of the modules it depends on to Kotlin, in `build/lithe/<module>/generated`, and prints the warnings of the Lithe compiler. The page
is rendered in the JVM of the build, so what a component prints while it renders shows as the build runs, ahead of the build log.

### Compiler errors

The errors of the Kotlin compiler name the generated files. With `--source-maps`, they point at the `.lithe` file, like the ones of the Lithe compiler:

```
app/src/App.lithe:12:8: Unresolved reference 'nope'.
```

Paths are relative to the project directory.

Source maps are off by default because they make the compilation of the components about 10% slower, and a build with errors is the only one that needs
them. They only concern the build log: a site ships no source map for the browser either way.

### Static pages

A page where nothing can change ships no JavaScript: the build writes no `app.mjs`, links no script and doesn't compile the browser code, which skips the
release link, most of the [build time](#build-time). The build log says when it happens. It needs every component `App` renders, directly or not, to be a
`.lithe` one that:

- declares only props without `var`, whose default is a constant if they have one, and script `val`s holding a constant, so no `state`, function, effect
  or other statement;
- has no event, binding, `@ref`, `@mount`, `@for`, `@when`, `@key`, `@await`, `@fun`, spread attribute other than its own `*prop`, variable
  tag or runtime value in its style block;
- writes only constants in its markup: literals, those `val`s, props and `@val`s, joined by operators.

A call (`format(date)`), a member (`user.name`), a string template or an `if` expression isn't constant, because it could read state or run browser code.
A component nothing renders doesn't count, and a Kotlin function with the name of a component makes the page ship its client.

### Link

The release link takes the whole program, removes dead code and applies compiler flags that nothing in an app has to set:

| Flag                                       | Effect                                                                                          |
|--------------------------------------------|-------------------------------------------------------------------------------------------------|
| `-Xes-long-as-bigint`                      | A `Long` is a JavaScript `bigint`, so the classes that emulate 64-bit integers are not shipped. The dev server sets it too, a `Long` is the same value in both builds. |
| `-Xir-minimized-member-names`              | Short names for members.                                                                        |
| `-Xir-generate-inline-anonymous-functions` | A lambda is written where it is used instead of through a named function of its own.             |

Together they take the client of `todo` from 72.4 KB to 60.4 KB minified (measured on 2026-11-26).

### Minification

[esbuild](https://esbuild.github.io) 0.28.2 minifies the linked client. The first site build downloads its native binary (about 4.8 MB) from the npm registry
into the build cache and checks it against the registry checksum, so neither Node nor Bun is needed. What happens to the client:

- The polyfills of the ES2015 link are removed, because every Baseline browser has those functions. A polyfill the build doesn't know fails it, so a needed
  one is never dropped silently.
- `--bundle` tree shakes and `--minify --target=es2022` minifies.
- `--mangle-props=_k\$$` shortens the members Kotlin renames. Its numbered fields (`_1`) keep their names: the pattern that matches them also renames data
  keys like `address_line_1`, and a component reading such a key from JSON would break. The clients of `markup` and `todo` have no numbered field.

esbuild is chosen over SWC for its speed, for about 2 KB of difference in output size on a Kotlin/JS site. A site ships no source map. The
[dev server](dev-server.md) doesn't minify.

### Build cache

Builds keep their intermediate outputs in `build/lithe-cache`, addressed by a hash of their inputs, and share them between the apps of the project:

| Step                 | Reused until one of these changes                                                                    |
|----------------------|------------------------------------------------------------------------------------------------------|
| `dependencies-<app>` | The wrapper, `project.yaml`, a version catalog, a `module.yaml` or a template.                       |
| `jvm-<module>`       | The sources of the module, its settings, anything it is compiled against, or the code of the builder. |
| `js-<module>`        | Same as above.                                                                                       |
| `link-<app>`         | One of the compiled modules or libraries.                                                            |
| `minify-<app>`       | The link, or the version or flags of esbuild.                                                        |
| `esbuild`            | The pinned version of esbuild.                                                                       |

Static rendering always runs, because the app can read files or the clock while it renders. Each step keeps its 8 latest outputs, and deleting the folder is
always safe. The [dev server](dev-server.md) only shares the `dependencies-<app>` step, and `jvm-<module>` for a site: it compiles and links the client
incrementally in its own folder.

### Build time

Measured on 2026-11-27 on an AMD Ryzen 5 3600 (6 cores, 12 threads, 32 GB RAM), Windows 11, Kotlin 2.4.21. Each row is the median of 20 site builds, 10 in
each of 2 warm JVMs after 2 warm-up builds, with an edit to the app before each one.

| Example  | Total    | Release link | Minification | Static rendering | Compiling the app (JVM) | Compiling the app (JS) |
|----------|---------:|-------------:|-------------:|-----------------:|------------------------:|-----------------------:|
| `markup` | 3,950 ms |     3,277 ms |        81 ms |            26 ms |                  337 ms |                 454 ms |
| `todo`   | 4,695 ms |     3,524 ms |       107 ms |           119 ms |                  703 ms |                 860 ms |

The JVM output compiles and renders the page while the client compiles, links and is minified, so the phases add up to more than the total.

A `cli` run starts a new JVM, which compiles everything cold: a build of `markup` with an empty cache takes 28.3 s to 28.4 s (3 runs), of which about 1.4 s
download and run esbuild.

## End to end tests

The `e2e` module builds each example of `examples/features/`, `examples/tasks` and `examples/todo`, compares the page and the stylesheet with
`e2e/goldens/`, and drives the page in a headless Chrome:

- The page hydrates without changing the server DOM: the server nodes stay in the page, with the same text and attributes. A page that reads the browser
  as it starts, like `tasks` with its storage, only drops what its code replaces.
- The interactions of each feature update the page, and the page reports no error.
- A keyed list follows 400 seeded random inserts, removals and reorders, and keeps the node of every item that stays.
- A server page altered on the way (missing, extra or different nodes and texts, within what [hydration](runtime.md#hydration) repairs) ends up with the
  same DOM as an untouched one.
- A component without style generates no stylesheet.

The tests are skipped when no Chrome is found, `CHROME` sets its path. A missing golden is written and fails its test, so it gets reviewed; with
`UPDATE_GOLDENS` set, every golden is rewritten. Each run writes the build time, the file sizes and the time from the end of parsing to a hydrated page of
every example to `build/lithe/e2e-metrics.md`.

The examples build in parallel, and a page is only tested and measured while none builds. An example whose inputs are unchanged since the last run reuses the
[build cache](#build-cache): on the machine above, a run of every test takes 66 s to 69 s with an empty cache (3 runs) and a median of 14.5 s when nothing
changed (14.2 s to 15.2 s, 10 runs).
`./kotlin test -m e2e --include-classes='*FlowTest'` runs one example.

## Benchmarks

`benchmarks/table` is a page with the table operations of [js-framework-benchmark](https://github.com/krausest/js-framework-benchmark), pre-rendered
with 1,000 rows, plus the reactivity graphs of
[Svelte's benchmarks](https://github.com/sveltejs/svelte/tree/main/benchmarking/benchmarks/reactivity). With `LITHE_BENCH` set, the `e2e` test
`BenchmarkTest` builds it, measures it in headless Chrome and writes the medians and standard deviations to `build/lithe/benchmarks.md`:

```shell
LITHE_BENCH=1 ./kotlin test -m e2e --include-classes='*BenchmarkTest'
```

| Variable              | Effect                                                                                                          |
|-----------------------|-----------------------------------------------------------------------------------------------------------------|
| `LITHE_BENCH_THROTTLE` | Slows the CPU down that many times.                                                                             |
| `LITHE_BENCH_DIST`    | Measures the site in that folder instead, like the same page written with another library. The graphs are skipped. |
| `LITHE_BENCH_PROFILE` | Prints the functions where the named operation spends its time. Point `LITHE_BENCH_DIST` to a build that isn't minified to read their names. |

Two more benchmarks run on the JVM with the same variable: `RenderBenchmarkTest` (`-m runtime -p jvm`) renders a page of 1,000 rows, and
`CompilerBenchmarkTest` (`-m compiler`) compiles the components of the examples and a large generated one. Both print their medians.

The rows take their labels from a seeded generator, so every run renders the same ones. Close other programs while it runs, and compare runs made back to
back: the times of one machine move by 10 to 20% between sessions.

## Tests on Kotlin/JS

The toolchain compiles and links JS test sources, but has no JS test runner: `./kotlin test` runs common tests on the JVM only. Code under `src@js/` is
verified by the end to end tests.
