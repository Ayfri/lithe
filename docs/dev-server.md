# Dev server

The `devserver` module serves an app while you edit it. It rebuilds the app in its own JVM when a file changes and tells every open browser tab to reload,
to swap a stylesheet, or to show the build error. It builds with the `builder` module, which runs the Kotlin Build Tools API.

## Running

From the project root:

```
.\kotlin.bat run -m devserver -- --module examples/todo
```

It serves two kinds of modules:

- A [static site](development.md#static-sites), which has a `src/App.lithe`: the page is rendered at build time and hydrated, like a production build.
- A Kotlin app without it, like `examples/hello`, a `js/app` module that only holds Kotlin.

| Option             | Default                      | Effect                                                                                           |
|--------------------|------------------------------|--------------------------------------------------------------------------------------------------|
| `--module <dir>`   |                              | Module to build and serve. Its name is the last path segment (`todo` for `examples/todo`).       |
| `--root <dir>`     | `build/lithe-dev/<module>/dist` for a site, otherwise the module resources then `build/lithe-dev/<module>/out` | Directory to serve, repeatable. The first root that has the file wins. Required without `--module`. |
| `--watch <dir>`    | the module and its dependencies, or the roots | Extra directory to watch, repeatable. With `--module`, the default also covers every module listed under `dependencies:` of a `module.yaml` by relative path (`- ../../runtime`), recursively, so editing `runtime` rebuilds the app. |
| `--project <dir>`  | current directory            | Project directory holding the `kotlin` wrapper. Relative paths of the other options are resolved against it. |
| `--toolchain-cache <dir>` | the toolchain's default location | Shared cache of the toolchain, where the library klibs and the Compose compiler plugin are. |
| `--host <host>`    | `127.0.0.1`                  | Address to bind, an IPv6 address is bracketed in URLs. `0.0.0.0`, `::` and `0:0:0:0:0:0:0:0` expose the server to the network and turn the `Host` check off. |
| `--port <port>`    | `8080`                       | Port from 0 to 65535. `0` picks a free one.                                                      |
| `--debounce <ms>`  | `50`                         | Quiet time from 0 to 60000 before a batch of changes is handled. Editors save through a temp file and a rename, so one save is several events. The value is chosen, not measured. |

Without `--module`, the files are served as they are and only the notifications are sent (static mode).

## Build

With `--module`, the server builds before the first change and again for each batch of changes, then notifies the tabs. The build runs inside the server's JVM
through the Kotlin Build Tools API, so the compiler stays loaded between builds:

1. The module and the modules it lists under `dependencies:` by relative path are compiled to klibs, dependencies first. A module is compiled again only when
   one of its sources, its settings, a library or one of its dependencies changed.
2. The app is linked to ES modules, one file per Kotlin module, with an incremental cache. A library (the Kotlin standard library, `kotlin-browser`) is
   linked once and left alone afterwards.
3. The tabs are notified.

A site is built in `build/lithe-dev/<module>`: its `.lithe` files are compiled to Kotlin with [source maps](development.md#compiler-errors), so the errors
of both compilers point at them, then the two steps above run for the client while the changed modules are compiled for the JVM and the page is rendered,
in the server's JVM too. What a component prints during static rendering shows in the terminal of the server. A static render that doesn't end within 30
seconds fails the build, and the [error panel](#error-panel) shows where the render is stuck. Nothing is minified, and `dist` holds the
page, the resources, `app.css` and the linked modules, of which a build only writes the files that differ. A [static page](development.md#static-pages-and-islands) has
no client to build.

The Kotlin of this build reads the strings of the markup from [tables](compiler.md#generated-code): the texts, the comments, the values of static
attributes and of the quoted props of components, and the HTML of the parts that never change. An edit of those alone, like a word, a class or a static
element added inside static markup, leaves the Kotlin as it was, so nothing compiles: the build runs the Lithe compiler, renders the page with the new
tables and writes the ones of the browser into `index.html`, in a script the client reads before it hydrates. An edit that touches Kotlin, or that adds or
removes something the client builds on its own, like an expression, a block or a component, compiles as usual.

The library klibs come from the toolchain. The server runs `kotlin show dependencies --module=<module>`, looks every coordinate it prints up in the
Maven-layout cache of the toolchain and keeps those that have a `.klib`. The answer is kept in the [build cache](development.md#build-cache), so the
toolchain only runs again once the wrapper, `project.yaml`, a version catalog, a `module.yaml` or a template changes. `compose: enabled` makes the
toolchain depend on the Compose resources library, which brings Compose UI, foundation and skiko: the server leaves that library and everything below it
out, unless a module has a `composeResources` folder.

Some batches need no build:

| Batch                                                                     | What happens                                                 |
|---------------------------------------------------------------------------|--------------------------------------------------------------|
| Only files of `test`, `test@<platform>` or `testResources` folders        | Nothing.                                                     |
| A Kotlin app, only files of its `resources/` directory                    | The change is announced, the directory is served as it is.   |
| A site, only images, fonts and stylesheets of its `resources/` directory  | They are copied to `dist`, then the change is announced.     |

The last two still build while a build error is showing, so the error clears only when a build passes. `resources/app.css` of a site always builds, because
the stylesheet of the components takes that name.

The rest of this section is about a Kotlin app, whose output is `build/lithe-dev/<module>/out`, the klibs and the cache next to it.

The toolchain does not process `resources/index.html` and does not run a `js/app` module. In module mode the server replaces `{{kotlin.scripts}}` in the
HTML it serves with `<script type="module" src="/<module>.mjs"></script>`. It serves the module resources first, then the linked output, so `/hello.mjs` and
the `index.html` of the module are both reachable. A URL that names a directory without the trailing slash redirects to the slash, so the relative links of
its page resolve.

## How a change reaches the browser

| Change                      | Event          | In the browser                                                      |
|-----------------------------|----------------|---------------------------------------------------------------------|
| A build starts              | `building`     | The tab shows its loading state, like during a reload, and a [loading indicator](#loading-indicator) appears. |
| Only `.css` files changed   | `css`          | The matching `<link rel="stylesheet">` is swapped without navigation. |
| A build changed no served file | `css`       | Nothing, the loading indicator leaves.                              |
| Anything else               | `reload`       | The page reloads.                                                   |
| The build failed, or threw, for instance on a file deleted while it runs | `build-error` | The [error panel](#error-panel) appears, with the stack trace in the log when the build threw. The page is not reloaded. |
| The server restarted, or a build finished while the tab was disconnected | `hello` with another version | The page reloads. |
| The first build ended         | `reload`       | The page reloads, including tabs opened while it ran.               |

The files that count are the ones a site build changes in `dist`, and the edited ones otherwise. So on a site, editing the `<style>` block of a component
swaps `app.css` and keeps the state of the page, unless the edit also changes the page or the client, as a selector that gives elements the scope class or a
runtime value does.

A batch that needs a build waits for it before it announces the result (see [Rebuild cost](#rebuild-cost)). A build that fails keeps the error panel until
the next successful build, including for tabs that connect or reload in the meantime. A reload loses the state of the page. Changes made while a build runs
are merged into the next batch. If a stylesheet changes again before its swap has loaded, the pending swap is dropped and redone.

## Loading indicator

While a build runs, tabs that connect meanwhile included, the page stays visible and usable:

- A small indicator at the top shows the time the build has taken. It fills up over the time the last successful build took, linearly up to 90% and slower
  after that. The first successful build of a server starts from cold compilers, so until a later one gives a time, a bar slides across the indicator.
- In a browser with the [Navigation API](https://developer.mozilla.org/docs/Web/API/Navigation_API), the client intercepts a reload of the page, which puts
  the tab in its loading state, spinner and stop button included, without loading anything. Code of the page that listens to `navigate` receives that
  event, a `reload` whose `info` is a symbol. A page that holds a `history.state` only gets the indicator, because an intercepted reload clears it.

## Error panel

The panel lists the errors then the warnings of the build log, each with its file, line and column, and folds the full log. Escape or a click outside closes
it. Each entry has:

- **IDEA**: opens the file through the [JetBrains Toolbox](https://www.jetbrains.com/toolbox-app/), in the project named like the `--project` directory. It
  is absent for a file outside that directory.
- **VS Code**: opens the file at that line and column.
- **Copy**: copies `file:line:column: message`, and **Copy all** every entry.

The browser asks before it opens an editor. IntelliJ counts a tab as several columns in these links, so on an indented line the caret lands left of the
reported column. Copying isn't possible on a page served over the network with plain HTTP, because browsers only give the clipboard to secure pages.

## Protocol

The server answers on the root of its address. A path without extension that a browser asks as a page (`Accept: text/html`) and that no file matches is a
[route](runtime.md#routing) of the app, so it gets the page of the app. The client script tag is injected before `</head>` of every HTML response, and
before the end of the 404 page. Its URL carries a version, `/__lithe/client.js?v=<boot>-<n>`, where `<boot>` changes on every server start and `<n>` counts the changes announced
since. The server sends the same value in `hello`, and the client reloads when the two differ.

| Endpoint              | Content                                                                 |
|-----------------------|-------------------------------------------------------------------------|
| `/__lithe/client.js`  | The client, an ES module.                                               |
| `/__lithe/events`     | A `text/event-stream`, one `data:` line per line of text.               |

| Event         | Data                                  | Client behavior                                       |
|---------------|---------------------------------------|-------------------------------------------------------|
| `hello`       | version                               | A version other than the one in the script URL reloads the page. |
| `building`    | milliseconds the build may take, empty if unknown | Show the loading indicator.           |
| `reload`      | empty                                 | Reload.                                               |
| `css`         | changed `.css` file names, one per line, empty if no served file changed | Swap the matching stylesheets, reload if names are given and none match. |
| `build-error` | the build log without ANSI escapes    | Show the error panel.                                 |
| `template`    | reserved                              | Not handled yet.                                      |

Responses are served with `Cache-Control: no-store`, and with `text/javascript` for `.js` and `.mjs`, as module scripts require. Caching the linked modules
isn't done, the page fetches every module again on a reload.

## Rebuild cost

Linking the client is most of a build that changes it. A style edit of a component links nothing, and a stylesheet of `resources/` needs no build:
[Benchmarks](benchmarks.md#dev-server) has the time from a save to the event of each kind of edit, and of a first build.

## Limits

- Seeing a change of the code of a component without a Kotlin compile isn't possible, because the browser runs the compiled code: only the
  [strings of the markup](#build) are read at runtime.
- Watching directories on macOS isn't possible without polling, because the JDK watcher polls there: changes show up with a delay.
- More than a few tabs on one origin isn't possible, because each tab holds one of the 6 HTTP/1.1 connections a browser opens per origin.
- Network access isn't possible by default, because the server binds to `127.0.0.1` and rejects any `Host` other than the loopback names and the bind
  address (DNS rebinding guard). `--host 0.0.0.0` lifts both, and exposes the served files and the event stream to the network.
- Using the link output of the toolchain isn't possible for a module that uses Compose, because its per-file output has broken imports, see
  [Browser target](runtime.md#browser-target). The dev build links one file per Kotlin module, which loads.
- Building a module the toolchain has never built isn't possible, because the library klibs and the Compose compiler plugin are taken from the toolchain
  cache: build it once with `kotlin build -m <module>` first.
- Applying every setting of a `module.yaml` isn't possible, because the server reads three things from it with a line scan: a `kmp/` product, `compose: enabled`
  and the relative `dependencies:`. Compiler options, other compiler plugins and other settings are ignored.
- Finding the toolchain cache on macOS and Linux isn't verified: only the Windows location (the default of `--shared-cache-dir` printed by `kotlin --help`)
  is. `--toolchain-cache` overrides the default.
- Relying on a stable compiler interface isn't possible, because the Kotlin Build Tools API is experimental. The dependency is pinned in
  `builder/module.yaml` and has to follow the Kotlin version of `kotlin.module-template.yaml`.
- Keeping the page state across edits of Kotlin, markup or script isn't possible, because the page reloads.
- Seeing a change of the `dependencies:` or settings flags of a module isn't possible without restarting the server, which reads the module graph once.
- Following symlinks out of a served root isn't possible, because every path is checked against the real path of its root.
- Recovering from an `OutOfMemoryError` isn't possible, because the JVM can't be trusted after one: the server stops.
- Stopping a static render stuck in a loop that never waits isn't possible, because the JDK has no `Thread.stop` anymore: the render is interrupted, which only
  frees one that waits, so a loop keeps one thread busy until the server stops.
- Old browsers aren't supported, because the client targets Baseline early 2025 (ES modules, `EventSource`, the Popover API) and has no fallback.
