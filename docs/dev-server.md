# Dev server

The `devserver` module serves an app while you edit it. It rebuilds the Kotlin/JS code in its own JVM when a file changes and tells every open browser tab
to reload, to swap a stylesheet, or to show the build error. It builds with the `builder` module, which runs the Kotlin Build Tools API.

## Running

From the project root:

```
.\kotlin.bat run -m devserver -- --module examples/hello
```

| Option             | Default                      | Effect                                                                                           |
|--------------------|------------------------------|--------------------------------------------------------------------------------------------------|
| `--module <dir>`   |                              | Module to build and serve. Its name is the last path segment (`hello` for `examples/hello`).     |
| `--root <dir>`     | module resources, then `build/lithe-dev/<module>/out` | Directory to serve, repeatable. The first root that has the file wins. Required without `--module`. |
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
2. The app is linked to ES modules, one file per Kotlin module, with an incremental cache. A library (the Kotlin standard library, the Compose runtime) is
   linked once and left alone afterwards. The output is `build/lithe-dev/<module>/out`, the klibs and the cache are next to it.
3. The tabs are notified.

The library klibs come from the toolchain. The server runs `kotlin show dependencies --module=<module>` once, and again when a `module.yaml` changes, and
looks every coordinate it prints up in the Maven-layout cache of the toolchain, keeping those that have a `.klib`. The answer is kept in the
[build cache](development.md#build-cache), so a restart doesn't run the toolchain again. `compose: enabled` makes the toolchain
depend on the Compose resources library, which brings Compose UI, foundation and skiko: the server leaves that library and everything below it out, unless a
module has a `composeResources` folder.

A batch whose files are all under the `resources/` directory of the module skips the build, because that directory is served straight from the source. It
does not skip while a build error is showing, so the next edit rebuilds and the error clears only when the build passes.

The toolchain does not process `resources/index.html` and does not run a `js/app` module. In module mode the server replaces `{{kotlin.scripts}}` in the
HTML it serves with `<script type="module" src="/<module>.mjs"></script>`. It serves the module resources first, then the linked output, so `/hello.mjs` and
the `index.html` of the module are both reachable. A URL that names a directory without the trailing slash redirects to the slash, so the relative links of
its page resolve.

## How a change reaches the browser

| Change                      | Event          | In the browser                                                      |
|-----------------------------|----------------|---------------------------------------------------------------------|
| Only `.css` files changed   | `css`          | The matching `<link rel="stylesheet">` is swapped without navigation. |
| Anything else               | `reload`       | The page reloads.                                                   |
| The build failed            | `build-error`  | An overlay shows the build log, the page is not reloaded.           |
| The server restarted, or a build finished while the tab was disconnected | `hello` with another version | The page reloads. |
| The first build ended         | `reload`       | The page reloads, including tabs opened while it ran.               |

A batch that needs a build waits for it before the tabs are notified (see Rebuild cost). A build that fails keeps the overlay until the next successful
build, including for tabs that connect or reload in the meantime. Kotlin edits reload the page, so the state of the page is lost. Changes made while a build
runs are merged into the next batch. If a stylesheet changes again before its swap has loaded, the pending swap is dropped and redone.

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
| `reload`      | empty                                 | Reload.                                               |
| `css`         | changed `.css` file names, one per line | Swap the matching stylesheets, reload if none match. |
| `build-error` | the build log without ANSI escapes    | Show the overlay.                                     |
| `template`    | reserved                              | Not handled yet.                                      |

Responses are served with `Cache-Control: no-store`, and with `text/javascript` for `.js` and `.mjs`, as module scripts require. Caching the linked modules
isn't needed: a page whose modules are all fetched again is hydrated 127 ms after the navigation (see Rebuild cost).

## Rebuild cost

Measured on 2026-11-26 on an AMD Ryzen 5 3600 (6 cores, 12 threads, 32 GB RAM), Windows 11, Kotlin 2.4.20, on a copy of `examples/hello` and `runtime`. Rows
with a sample count discard 3 warm-up runs first. Rows marked "single run" were measured once.

| What                                                                                          | Min     | Median  | Max     |
|-----------------------------------------------------------------------------------------------|---------|---------|---------|
| First build with nothing cached, from the process start (single run)                          |         | 39.4 s  |         |
| First build after a restart, with the cache of the previous run (single run)                  |         | 14.4 s  |         |
| One-line Kotlin edit, build only, first 15 builds after the start (12 samples)               | 2.6 s   | 3.2 s   | 4.4 s   |
| One-line Kotlin edit, from the save to the page running the new code, hydrated, in headless Chrome, second series of 15 edits on the same server (12 samples) | 1.45 s | 1.67 s | 2.05 s |
| Navigation to a hydrated page, all modules fetched again (12 samples)                         | 115 ms  | 127 ms  | 150 ms  |

Raw samples (ms), in order: build only `3318, 3361, 2942, 3147, 3132, 3196, 3159, 3368, 4310, 4437, 2643, 2913`, save to hydrated page `1450, 1684, 1664,
1686, 1762, 1607, 1532, 1654, 1480, 2051, 1736, 1889`, navigation to hydrated `141, 127, 126, 119, 150, 127, 121, 134, 126, 115, 122, 131`.

The toolchain's own link (`kotlin task :hello:linkJs`) takes a median of 50.3 s after a one-line change (min 40.6 s, max 64.1 s, 10 samples measured the same
day on the same machine with a different harness), because every run starts a new JVM and the compiler writes one file per source file. Linking the
libraries the toolchain adds with `compose: enabled` gave 49 files and 15 MB of output instead of 11 files and 5.4 MB, a median build of 4.5 s instead of
3.2 s (12 samples each), and a first build of 71.9 s instead of 39.4 s (single runs).

## Limits

- Serving an app with `.lithe` components isn't possible yet, because the dev build compiles Kotlin sources only. [Build](development.md#static-sites)
  such an app with the `cli` module.
- Watching directories on macOS isn't possible without polling, because the JDK watcher polls there: changes show up with a delay.
- More than a few tabs on one origin isn't possible, because each tab holds one of the 6 HTTP/1.1 connections a browser opens per origin.
- Network access isn't possible by default, because the server binds to `127.0.0.1` and rejects any `Host` other than the loopback names and the bind
  address (DNS rebinding guard). `--host 0.0.0.0` lifts both, and exposes the served files and the event stream to the network.
- Using the link output of the toolchain isn't possible, because the compiler 2.4.21 writes one file per source file with broken relative imports in the
  Compose runtime modules, see [Browser target](runtime.md#browser-target). The dev build links one file per Kotlin module instead, which loads.
- Building a module the toolchain has never built isn't possible, because the library klibs and the Compose compiler plugin are taken from the toolchain
  cache: build it once with `kotlin build -m <module>` first.
- Applying every setting of a `module.yaml` isn't possible, because the server reads three things from it with a line scan: a `kmp/` product, `compose: enabled`
  and the relative `dependencies:`. Compiler options and other settings are ignored.
- Finding the toolchain cache on macOS and Linux isn't verified: only the Windows location (the default of `--shared-cache-dir` printed by `kotlin --help`)
  is. `--toolchain-cache` overrides the default.
- Relying on a stable compiler interface isn't possible, because the Kotlin Build Tools API is experimental. The dependency is pinned in
  `builder/module.yaml` and has to follow the Kotlin version of `kotlin.module-template.yaml`.
- Keeping the page state across Kotlin edits isn't possible, because the output is reloaded as a whole.
- Following symlinks out of a served root isn't possible, because every path is checked against the real path of its root.
- Old browsers aren't supported, because the client targets Baseline early 2025 (ES modules, `EventSource`, the Popover API) and has no fallback.
