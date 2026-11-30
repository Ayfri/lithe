# Development

Every command goes through the toolchain wrapper at the project root (`./kotlin` on Linux and macOS, `.\kotlin.bat` on Windows). The first run downloads the
toolchain and a JDK into the user cache. `kotlin.module-template.yaml` sets the Kotlin version of every module.

| Command                                   | Effect                                  |
|-------------------------------------------|-----------------------------------------|
| `./kotlin build`                          | Compile every module.                   |
| `./kotlin test`                           | Run the tests of every module, the [end to end tests](#end-to-end-tests) included. |
| `./kotlin test -m runtime`                | Run the tests of one module.            |
| `./kotlin test -m runtime -p jvm`         | Run the tests of one module on one platform. |
| `./kotlin test -m devserver --exclude-tag=toolchain` | Leave out the classes that build a site with the real toolchain, which take most of the module's time (31 s against 2 minutes). |
| `./kotlin run -m cli -- examples/todo`    | Build the static site of an app, see [Static sites](#static-sites). |
| `./kotlin build -m hello -v release`      | Link the `hello` example, see [Browser target](runtime.md#browser-target). |
| `./kotlin run -m devserver -- --module examples/todo` | Serve `todo` with live reload, see [Dev server](dev-server.md). |
| `./kotlin run -m devserver -- --module examples/tasks` | Serve the task app. |
| `./kotlin publish mavenLocal`             | Publish the library modules to the local Maven repository, see [Publishing](#publishing). |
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
| `app.mjs`    | The client, which hydrates the page or its [islands](#static-pages-and-islands). Linked with dead code removal and [minified](#minification). A static page has none. |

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

### Static pages and islands

The build decides what the browser runs, from what each component asks of it. A component needs the browser when it:

- listens to an event, binds a value, takes a reference with `@ref` or `@mount`, or calls `mount` or `effect`;
- waits for a value with `@await`, or keeps a statement that uses a browser API, a [page value](syntax.md#window-document-and-body) included;
- reads a state that a `.kt` file declares at its top level or in an `object`, or calls a top-level function of a `.kt` file that does, directly or through others;
- renders a name that isn't a `.lithe` component of the build, a Kotlin function that can hold any state;
- gives content, a function or attributes for a rest prop to a component that needs the browser, since those can't be written in the page as data.

Everything else only computes its markup from its props, so its output at build time says all it will ever show: a `state` nothing writes, a loop, an `if`,
a call, a member or a string template are fine there. What happens to the page depends on `App`:

| `App` | The build writes |
|-------|------------------|
| Needs the browser, or renders a component that does and is one of those above | `app.mjs`, which [hydrates the whole page](runtime.md#hydration). |
| Needs the browser nowhere below it | No `app.mjs`: no script, and the browser code isn't compiled, which skips the release link, most of the [build time](#build-time). The build log says when it happens. |
| Doesn't, but renders components that do | `app.mjs` with the code of those [islands](runtime.md#islands) only: `App` and everything above them is never hydrated. |

An island is the outermost component of its tree that needs the browser. The page holds it between two comments, with the props its parent gave, so every
prop of an island crosses from the build to the browser as JSON:

- A `String`, a number, a `Boolean` and a `List` of those are read as they are, which costs nothing in the client.
- Any other type goes through [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization): a class or an enum marked `@Serializable`, and lists,
  sets, maps and nullables of those and of the primitives. The module that declares the class enables the plugin with
  `settings: kotlin: serialization: enabled` and the dependency `$kotlin.serialization.json` in its `module.yaml`. The server writes the JSON with the
  library, and the client reads the parsed value with the serializers of the plugin, written out as `Item.serializer()` and `ListSerializer(...)`, and a
  decoder of Lithe, without the JSON of the library. That adds about 43 KB to the client of a page (78 KB measured on `examples/features/islands`, 35 KB with
  plain props only), so plain props are the cheap way. A generic class goes through `serializer<T>()`, which looks the serializer up when the page runs and
  adds about 75 KB more, since that brings the built-in serializers of `Instant`, `Uuid`, `Duration` and the unsigned numbers. A sealed or open class isn't
  read, and a `Long` above 2^53 loses its low digits, since the page parses the JSON into JavaScript numbers.
- Markup without parameters (`@Markup () -> Unit`, the children included) stays HTML of the page: the server writes it between two `lithe-slot` comments
  where the island renders it, or in a `<template lithe-slot>` after the island when it doesn't, and the browser takes it from there, so the code of the
  parent never reaches the client. It never changes, since the parent doesn't run in the browser. When the markup renders an island itself, the
  component that gives it needs the browser, since islands don't nest.
- A function, markup with parameters or a rest prop can't cross. A component that gives one to an island needs the browser itself, and the island is that
  component then. When one reaches the build anyway (a function in a variable, not a lambda), the render fails and names the prop.

A state that an island changes isn't seen by a component rendered at build time, since that one never runs again. Two islands share state through a
variable of a `.kt` file, which both read.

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
- The property objects of delegated local variables are removed. Kotlin/JS builds one for every read of a `by` variable, and the inline operators of the
  [runtime](runtime.md#decisions) leave it unused, so a read allocates nothing, and a client with no other property reference ships no reflection support.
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

The release link is most of a build. The JVM output compiles and renders the page while the client compiles, links and is minified. A `cli` run starts a
new JVM, which compiles cold what changed: [Benchmarks](benchmarks.md#site-builds) has the times.

## Publishing

`runtime`, `runtime-compose`, `compiler`, `kobweb` and `gradle-plugin` enable their publication, as `io.github.ayfri.lithe:<module>:0.1.0-SNAPSHOT`: the
group and the version are in `kotlin.module-template.yaml`. `./kotlin publish mavenLocal` writes them to `~/.m2/repository` with their Gradle module
metadata, so a Gradle project resolves their JVM and JavaScript variants. No module is published to a remote repository. `gradle-plugin` compiles against
the Gradle API that `dev.gradleplugins:gradle-api` copies to Maven Central (8.11) and the Kotlin Gradle plugin, which the build that applies it gives.

### Kobweb example

`examples/kobweb` is a Gradle project, not a module of the toolchain: it needs the publication above and a JDK 17 or later. From `examples/kobweb/site`,
with the Kobweb CLI:

| Command                                      | Effect                                                                                  |
|----------------------------------------------|-----------------------------------------------------------------------------------------|
| `kobweb run`                                 | Serve the site and its API routes on port 8080 while editing, `kobweb stop` ends it.    |
| `kobweb export --layout fullstack`           | Write the site to `.kobweb/site`, with the server that holds the API routes.            |
| `kobweb run --env prod --layout fullstack`   | Serve that site on port 8080.                                                           |

[Kobweb](runtime.md#kobweb) describes what the site does with Lithe.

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
[build cache](#build-cache): on the machine of the [benchmarks](benchmarks.md), a run of every test takes 165 s to 175 s with an empty cache (3 runs) and
37 s to 38 s when nothing changed (10 runs). `./kotlin test -m e2e --include-classes='*FlowTest'` runs one example.

## Benchmarks

[Benchmarks](benchmarks.md) has every figure, and [how to run them](benchmarks.md#running-them).

## Tests on Kotlin/JS

The toolchain compiles and links JS test sources, but has no JS test runner: `./kotlin test` runs common tests on the JVM only. Code under `src@js/` is
verified by the end to end tests.
