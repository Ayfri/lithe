# Dev server

The `devserver` module serves an app while you edit it. It rebuilds through the toolchain when a file changes and tells every open browser tab to reload,
to swap a stylesheet, or to show the build error. It only uses the JDK, so it adds no dependency.

## Running

From the project root:

```
.\kotlin.bat run -m devserver -- --module examples/hello
```

| Option             | Default                      | Effect                                                                                           |
|--------------------|------------------------------|--------------------------------------------------------------------------------------------------|
| `--module <dir>`   |                              | Module to build and serve. Its name is the last path segment (`hello` for `examples/hello`).     |
| `--root <dir>`     | module resources, then output | Directory to serve, repeatable. The first root that has the file wins. Required without `--module`. |
| `--watch <dir>`    | the module and its dependencies, or the roots | Extra directory to watch, repeatable. With `--module`, the default also covers every module listed under `dependencies:` of a `module.yaml` by relative path (`- ../../runtime`), recursively, so editing `runtime` rebuilds the app. |
| `--project <dir>`  | current directory            | Project directory holding the `kotlin` wrapper. Relative paths of the other options are resolved against it. |
| `--host <host>`    | `127.0.0.1`                  | Address to bind, an IPv6 address is bracketed in URLs. `0.0.0.0`, `::` and `0:0:0:0:0:0:0:0` expose the server to the network and turn the `Host` check off. |
| `--port <port>`    | `8080`                       | Port from 0 to 65535. `0` picks a free one.                                                      |
| `--debounce <ms>`  | `50`                         | Quiet time from 0 to 60000 before a batch of changes is handled. Editors save through a temp file and a rename, so one save is several events. The value is chosen, not measured. |

With `--module`, the server runs `kotlin task :<module>:linkJs` in the project directory once before the first change, and again for each batch of changes,
then notifies the tabs. Without it, the files are served as they are and only the notifications are sent (static mode).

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

A batch that needs the toolchain waits for it before the tabs are notified (see Rebuild cost). A build that fails keeps the overlay until the next
successful build, including for tabs that connect or reload in the meantime. Kotlin edits reload the page, so the state of the page is lost. Changes made
while a build runs are merged into the next batch. If a stylesheet changes again before its swap has loaded, the pending swap is dropped and redone.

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

Responses are served with `Cache-Control: no-store`, and with `text/javascript` for `.js` and `.mjs`, as module scripts require.

## Rebuild cost

Every rebuild is a `kotlin task :hello:linkJs` run. Measured on 2026-11-26 on an AMD Ryzen 5 3600 (6 cores, 12 threads, 32 GB RAM), Windows 11, toolchain
0.14.1, JRE zulu 25.0.5.1, `examples/hello` with the dev server idle: 3 warm-up runs discarded, then 10 samples of wall time per row.

| Run                                              | Min (ms) | Median (ms) | Max (ms) |
|--------------------------------------------------|----------|-------------|----------|
| `kotlin show modules`, the CLI startup floor     | 3149     | 3724        | 4880     |
| `linkJs` with nothing changed                    | 3485     | 3874        | 4874     |
| `linkJs` after a one-line change in `main.kt`    | 40633    | 50346       | 64139    |

Raw samples, in order: startup floor `4880, 4590, 4000, 3977, 3829, 3479, 3619, 3242, 3331, 3149`, no change `4428, 3843, 3943, 3926, 4874, 3485, 3668, 3783,
3905, 3710`, `main.kt` change `58399, 48490, 42805, 55508, 64139, 45730, 52201, 47378, 40633, 52884`.

So a Kotlin edit takes about 50 s to build, and an edit outside `resources/` that changes no Kotlin takes about as long as a run with nothing changed
(about 3.9 s), because the toolchain runs even when nothing needs compiling. Edits under `resources/` skip the toolchain. A toolchain run starts a fresh
JVM each time and leaves no daemon behind.

## Limits

- Watching directories on macOS isn't possible without polling, because the JDK watcher polls there: changes show up with a delay.
- More than a few tabs on one origin isn't possible, because each tab holds one of the 6 HTTP/1.1 connections a browser opens per origin.
- Network access isn't possible by default, because the server binds to `127.0.0.1` and rejects any `Host` other than the loopback names and the bind
  address (DNS rebinding guard). `--host 0.0.0.0` lifts both, and exposes the served files and the event stream to the network.
- Running the output of the toolchain link in a browser isn't possible yet, because the toolchain emits broken imports in the Compose runtime modules,
  see [Browser target](runtime.md#browser-target). The server serves and reloads that output, it does not repair it.
- Keeping the page state across Kotlin edits isn't possible, because the output is reloaded as a whole.
- Following symlinks out of a served root isn't possible, because every path is checked against the real path of its root.
- Old browsers aren't supported, because the client targets Baseline early 2025 (ES modules, `EventSource`, the Popover API) and has no fallback.
