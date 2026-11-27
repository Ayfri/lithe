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
   one of its sources, its `module.yaml` or one of its dependencies changed.
2. The app is linked to ES modules, one file per Kotlin module, with an incremental cache. A library (the Kotlin standard library, `kotlin-browser`) is
   linked once and left alone afterwards.
3. The tabs are notified.

A site goes through more steps before the last one, in `build/lithe-dev/<module>`: its `.lithe` files are compiled to Kotlin with
[source maps](development.md#compiler-errors), so the errors of both compilers point at them, the changed modules are compiled for the JVM, and the page
is rendered while the client builds. Nothing is minified, and `dist` holds the page, the resources, `app.css` and the linked modules. A
[static page](development.md#static-pages) has no client to build.

The rest of this section is about a Kotlin app, whose output is `build/lithe-dev/<module>/out`, the klibs and the cache next to it.

The library klibs come from the toolchain. The server runs `kotlin show dependencies --module=<module>` once, and again when a `module.yaml` changes, and
looks every coordinate it prints up in the Maven-layout cache of the toolchain, keeping those that have a `.klib`. The answer is kept in the
[build cache](development.md#build-cache), so a restart doesn't run the toolchain again. `compose: enabled` makes the toolchain depend on the Compose
resources library, which brings Compose UI, foundation and skiko: the server leaves that library and everything below it out, unless a module has a
`composeResources` folder.

A batch whose files are all under the `resources/` directory of the module skips the build, because that directory is served straight from the source. It
does not skip while a build error is showing, so the next edit rebuilds and the error clears only when the build passes.

The toolchain does not process `resources/index.html` and does not run a `js/app` module. In module mode the server replaces `{{kotlin.scripts}}` in the
HTML it serves with `<script type="module" src="/<module>.mjs"></script>`. It serves the module resources first, then the linked output, so `/hello.mjs` and
the `index.html` of the module are both reachable. A URL that names a directory without the trailing slash redirects to the slash, so the relative links of
its page resolve.

## How a change reaches the browser

| Change                      | Event          | In the browser                                                      |
|-----------------------------|----------------|---------------------------------------------------------------------|
| A build starts              | `building`     | The tab shows its loading state, like during a reload, and a [loading indicator](#loading-indicator) appears. |
| Only `.css` files changed   | `css`          | The matching `<link rel="stylesheet">` is swapped without navigation. |
| Anything else               | `reload`       | The page reloads.                                                   |
| The build failed            | `build-error`  | The [error panel](#error-panel) appears, the page is not reloaded.  |
| The server restarted, or a build finished while the tab was disconnected | `hello` with another version | The page reloads. |
| The first build ended         | `reload`       | The page reloads, including tabs opened while it ran.               |

A batch that needs a build waits for it before it announces the result (see Rebuild cost). A build that fails keeps the error panel until the next
successful build, including for tabs that connect or reload in the meantime. Kotlin edits reload the page, so the state of the page is lost. Changes made
while a build runs are merged into the next batch. If a stylesheet changes again before its swap has loaded, the pending swap is dropped and redone.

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

The server answers on the root of its address. The client script tag is injected before `</head>` of every HTML response, and before the end of the 404
page. Its URL carries a version, `/__lithe/client.js?v=<boot>-<n>`, where `<boot>` changes on every server start and `<n>` counts the changes announced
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
| `css`         | changed `.css` file names, one per line | Swap the matching stylesheets, reload if none match. |
| `build-error` | the build log without ANSI escapes    | Show the error panel.                                 |
| `template`    | reserved                              | Not handled yet.                                      |

Responses are served with `Cache-Control: no-store`, and with `text/javascript` for `.js` and `.mjs`, as module scripts require. Caching the linked modules
isn't done, the page fetches every module again on a reload.

## Rebuild cost

Measured on 2026-11-26 on an AMD Ryzen 5 3600 (6 cores, 12 threads, 32 GB RAM), Windows 11, Kotlin 2.4.21, on a copy of `examples/hello` and `runtime`, with
the builds of the server run in one JVM:

| What                                                                     | Min    | Median | Max    |
|--------------------------------------------------------------------------|-------:|-------:|-------:|
| First build with an empty output folder (single run)                     |        | 24.7 s |        |
| Build after a one-line Kotlin edit (12 samples after 3 warm-up builds)   | 0.99 s | 1.06 s | 1.32 s |

Raw samples (ms), in order: `1188, 1233, 1315, 1176, 1059, 1104, 1039, 1051, 1009, 1026, 986, 1058`. The output is 14 modules, 1.45 MB.

## Limits

- Seeing a change of the markup or the styles of a component without a Kotlin compile and a page reload isn't possible yet: every change of a `.lithe`
  file goes through both compilers.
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
- Keeping the page state across Kotlin or `.lithe` edits isn't possible, because the output is reloaded as a whole.
- Following symlinks out of a served root isn't possible, because every path is checked against the real path of its root.
- Old browsers aren't supported, because the client targets Baseline early 2025 (ES modules, `EventSource`, the Popover API) and has no fallback.
