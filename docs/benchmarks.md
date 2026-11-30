# Benchmarks

Every figure of this page comes from one machine: an AMD Ryzen 5 3600 (6 cores, 12 threads, 32 GB RAM) on Windows 11, with Kotlin 2.4.21, esbuild
0.28.2, Svelte 5.59.2 and headless Chrome 158, measured on 2026-11-27 and 2026-11-28. Times are medians. They move by 10 to 20% from one session to the next, so only
times measured back to back compare.

| What                                    | Figure for                                                    |
|-----------------------------------------|---------------------------------------------------------------|
| [Client size](#client-size)             | What a browser downloads, against Svelte and Compose          |
| [Page load](#page-load)                 | Hydrating the `todo` page and answering a click               |
| [Table operations](#table-operations)   | Creating, updating and removing rows, against Svelte          |
| [Reactivity](#reactivity)               | The signals alone                                             |
| [Site builds](#site-builds)             | A production build                                            |
| [Dev server](#dev-server)               | From a save to the browser                                    |
| [Language server](#language-server)     | What an editor waits for                                      |
| [On the JVM](#on-the-jvm)               | Static rendering and the Lithe compiler                       |

## Client size

![JavaScript of the todo page, compressed with Brotli](charts/todo-size.svg)

The `todo` page of `examples/todo`, the same page written with Svelte and hydrated, and a reference build of the page on a runtime made with Compose:

| `app.mjs` of `todo` | Raw     | gzip    | Brotli  |
|---------------------|--------:|--------:|--------:|
| Lithe               |  55,522 |  19,045 |  16,885 |
| Svelte              |  63,090 |  24,367 |  22,001 |
| Compose             | 476,515 | 149,369 | 119,700 |

Sizes are in bytes, with Brotli at quality 11. The Compose build is minified more aggressively than the Lithe one. The repository holds it built, in
`benchmarks/harness/compose`, and building it again isn't possible because the repository holds no runtime made with Compose.

### Examples

![JavaScript of each example, compressed with Brotli](charts/example-sizes.svg)

Each example is built as a [site](development.md#static-sites). A [static page](development.md#static-pages-and-islands) ships nothing, and a client only carries the
blocks its components use: the link drops `@for`, `@await`, `<head>` and the others when nothing calls them. `compose` mounts a
[composable](runtime.md#compose), which brings the Compose runtime.

### Minification

What the [minification](development.md#minification) of a site build gains, in bytes:

| `app.mjs`                         | `markup` raw | gzip   | Brotli | `todo` raw | gzip   | Brotli |
|-----------------------------------|-------------:|-------:|-------:|-----------:|-------:|-------:|
| As linked                         |       52,909 | 10,869 |  9,559 |    177,110 | 32,646 | 27,122 |
| `esbuild --bundle --minify` alone |       18,054 |  6,782 |  6,062 |     57,558 | 19,738 | 17,503 |
| As the site build writes it       |       17,291 |  6,494 |  5,817 |     55,522 | 19,045 | 16,885 |

## Page load

![Load and click times of the todo page on a CPU slowed 4 times](charts/todo-load.svg)

The three builds of [Client size](#client-size), served with Brotli and nothing cached. Each load uses a fresh browser context, the builds take turns, and
each build first passes the same behavior checks.

- **Hydrate** is the time the client runs, until the microtasks it queues are done.
- **Ready** goes from the start of the navigation to the hydrated page.
- **Click** goes from a click that reverses the list to the change of the page.

| Build   | CPU | Hydrate  | Ready    | Click   | Ready on slow 4G |
|---------|----:|---------:|---------:|--------:|-----------------:|
| Lithe   |  1x |   8.6 ms |  58.9 ms |  1.4 ms |         458.4 ms |
| Svelte  |  1x |   9.2 ms |  60.5 ms |  1.7 ms |         482.5 ms |
| Compose |  1x |  39.1 ms |  94.0 ms | 11.3 ms |       1,001.6 ms |
| Lithe   |  4x |  48.7 ms | 101.2 ms |  9.5 ms |         547.2 ms |
| Svelte  |  4x |  47.5 ms |  99.3 ms | 11.8 ms |         550.8 ms |
| Compose |  4x | 187.0 ms | 383.0 ms | 57.5 ms |       1,186.0 ms |

40 loads on localhost, 20 on Chrome's slow 4G preset (150 ms round trip, 1.6 Mbit/s). Between Lithe and Svelte, the ranges of the hydration times overlap
widely: 7.1 to 12.4 ms against 7.1 to 13.2 ms at 1x.

## Table operations

![Table operations, Lithe and Svelte](charts/table-operations.svg)

`benchmarks/table` is a page with the table operations of [js-framework-benchmark](https://github.com/krausest/js-framework-benchmark), pre-rendered with
1,000 rows, against the same page written with Svelte and hydrated. Times are those of the script, the handler and the DOM writes, without style and
layout: the median of 20 runs, 10 for the rows marked 10k, averaged over two benchmark runs of each page, taking turns. The rows take their labels from a
seeded generator, so every run renders the same ones.

| Operation                  |    Lithe |  Svelte |
|----------------------------|---------:|--------:|
| Hydrate 1k rows (40 loads) |  16.3 ms |  9.8 ms |
| Create 1k rows             |   9.8 ms |  6.4 ms |
| Replace 1k rows            |  12.7 ms | 11.7 ms |
| Update every 10th row      |   0.7 ms |  0.7 ms |
| Select a row               |   0.5 ms |  0.6 ms |
| Swap two rows              |   0.6 ms |  0.5 ms |
| Move the last row first    |   0.6 ms |  0.4 ms |
| Reverse 1k rows            |   2.5 ms | 31.7 ms |
| Remove a row               |   0.4 ms |  0.5 ms |
| Append 1k rows             |   6.9 ms |  5.5 ms |
| Clear 1k rows              |   5.5 ms |  5.2 ms |
| Create 10k rows            |  71.3 ms | 59.6 ms |
| Select a row of 10k        |   1.9 ms |  4.1 ms |
| Clear 10k rows             |  52.3 ms | 53.1 ms |
| Heap with 10k rows         |  11.2 MB | 12.1 MB |

Creating and hydrating rows is where Lithe is behind: it creates one effect per binding, where Svelte groups the updates of a row. Selecting a row runs
the bindings of two rows only, through the [selector](compiler.md#generated-code) the compiler writes for the loop. Reversing moves rows with
`moveBefore`, which leaves more of the work to layout: these times leave it out, and with it a reversal takes about 40 ms on the Lithe page. The heap of
the Lithe page goes from 1.1 MB with no row to 11.2 MB with 10,000, and back to 1.2 MB once they are cleared.

## Reactivity

The reactivity graphs of [Svelte's benchmarks](https://github.com/sveltejs/svelte/tree/main/benchmarking/benchmarks/reactivity), on the table page:

| Graph     | Median  | Standard deviation |
|-----------|--------:|-------------------:|
| deep      | 2.35 ms |            0.25 ms |
| broad     | 1.30 ms |            0.17 ms |
| diamond   | 0.95 ms |            0.22 ms |
| triangle  | 0.50 ms |            0.25 ms |
| mux       | 1.60 ms |            0.26 ms |
| repeated  | 0.90 ms |            0.43 ms |
| unstable  | 1.10 ms |            0.34 ms |
| avoidable | 1.30 ms |            0.32 ms |
| fanout    | 4.70 ms |            0.38 ms |
| wide      | 0.50 ms |            0.10 ms |

## Site builds

A [production build](development.md#static-sites) of `todo` through the `cli` command, as the wall time of the command. These times and the ones of the
[dev server](#dev-server) are measured while an IDE, a browser and a game run on the machine, which slows what compiles:

| Build                                       | Samples |  Median |     Min |     Max |
|---------------------------------------------|--------:|--------:|--------:|--------:|
| Nothing changed since the last one          |      10 |  4.85 s |  4.60 s |  4.99 s |
| After an edit of the markup of a component  |      10 | 22.29 s | 19.43 s | 23.89 s |
| First one, with an empty build cache        |       3 | 31.95 s | 31.01 s | 39.86 s |

Each command starts a JVM, which compiles cold what changed. Inside one warm JVM, with an edit to the app before each build, most of the time is the release
link. The JVM output compiles and renders the page while the client compiles, links and is minified, so the phases add up to more than the total:

| Phase                         | `markup` |   `todo` |
|-------------------------------|---------:|---------:|
| **Whole build**               | 3,114 ms | 3,637 ms |
| Compile the components (Lithe) |    43 ms |    51 ms |
| Compile the app for the JVM   |   249 ms |   530 ms |
| Static rendering              |    21 ms |    94 ms |
| Compile the app for JS        |   334 ms |   627 ms |
| Release link                  | 2,590 ms | 2,792 ms |
| Minification                  |    67 ms |    89 ms |

Each figure is the mean of the medians of 2 runs of 10 builds, after 2 warm-up builds. The whole build takes 2.90 s to 3.43 s on `markup` and 3.39 s to
4.01 s on `todo`.

## Dev server

From the save of a file to the event the tab receives from the [dev server](dev-server.md), the 50 ms of `--debounce` included, 10 samples after 4 warm-up
edits:

| Edit                                                          | Event    |  Median |     Min |     Max |
|---------------------------------------------------------------|----------|--------:|--------:|--------:|
| `todo`, a text of the markup, which compiles nothing          | `reload` |  170 ms |  154 ms |  203 ms |
| `todo`, an expression of the markup                           | `reload` |  2.46 s |  2.18 s |  2.77 s |
| `todo`, code of a `mount` block, which only the client has    | `reload` |  2.09 s |  1.85 s |  2.17 s |
| `todo`, the `<style>` block of a component                    | `css`    |  0.54 s |  0.49 s |  0.72 s |
| `todo`, a stylesheet of `resources/`, which needs no build    | `css`    |   53 ms |   52 ms |   56 ms |
| `hello`, a Kotlin file                                        | `reload` |  1.23 s |  1.02 s |  1.37 s |

Linking the client is most of a build that changes it, and an edit of the [strings of the markup](dev-server.md#build) alone needs none. The first build of a
server, with an empty build cache (3 runs):

| App     |  Median |     Min |     Max |
|---------|--------:|--------:|--------:|
| `todo`  | 32.22 s | 31.87 s | 33.56 s |
| `hello` | 28.63 s | 27.85 s | 30.36 s |

## Language server

The [language server](editors.md) reading the documentation of IntelliJ IDEA. The first two rows are the medians of 2 starts on the `components` example (7
components, 111 lines), the next three of 60 warm requests on it. The last two are what an editor that asks again for everything after a change waits for,
errors, highlighting, inlay hints, structure, folding, colors, fixes and every lens, with the whole repository open (30 warm rounds):

| Wait                                                     | Java 25 | Java 17 |
|----------------------------------------------------------|--------:|--------:|
| Start to the first answer                                |  349 ms |  376 ms |
| Errors of the first file                                 |  277 ms |  322 ms |
| Errors after a change                                    |   42 ms |   49 ms |
| Completion                                               |  2.7 ms |  2.7 ms |
| Highlighting                                             |  0.6 ms |  0.6 ms |
| Everything, `App.lithe` of `components` (46 lines)       |   47 ms |   50 ms |
| Everything, `App.lithe` of `tasks` (472 lines)           |   60 ms |   69 ms |

The first request after a change reads the changed module again: the errors in this table, or a completion that arrives before them.

## On the JVM

| What                                                              | Median  | 10th to 90th percentile |
|-------------------------------------------------------------------|--------:|------------------------:|
| Static rendering of a page of 1,000 rows (186,980 characters)     | 1.28 ms |         1.23 to 1.39 ms |
| Compiling the 55 components of the examples (58,505 characters)   | 19.1 ms |         18.4 to 19.9 ms |
| Compiling a component of 300 sections (160,690 characters)        | 67.3 ms |         65.4 to 72.6 ms |

Each figure is the median run of three, 300 measured iterations after 300 warm-up ones, 20 after 20 for the large component.

## Running them

The scripts of `benchmarks/harness` run with [Bun](https://bun.sh) from that folder and write their figures to `results/`, which `bun charts.ts` draws
into `docs/charts/`. They run one at a time, with the other programs closed.

| Command                                                      | Measures                                                                          |
|--------------------------------------------------------------|-----------------------------------------------------------------------------------|
| `bun install`, `bun run svelte`                              | Nothing, they build the Svelte pages.                                             |
| `bun sizes.ts`                                               | The size of every example.                                                        |
| `bun load.ts 40 lithe=<dist> svelte=out/todo/site compose=compose` | [Page load](#page-load), 20 runs with `NET=slow4g` for the slow network. `<dist>` is the folder a [site build](development.md#static-sites) of `todo` writes. |
| `bun table.ts 2`                                             | [Table operations](#table-operations), through the `e2e` test `BenchmarkTest`.    |
| `bun rebuild.ts 10`                                          | [Site builds](#site-builds) and the [dev server](#dev-server). It edits `todo` and `hello` and puts them back. |
| `bun editor.ts 30 <java>...`                                 | [Language server](#language-server), `IDE_HOME` naming an IDE for its documentation. |
| `bun charts.ts`                                              | Nothing, it draws the charts.                                                     |

The other benchmarks are tests that run when `LITHE_BENCH` is set, and print their figures:

```shell
LITHE_BENCH=1 ./kotlin test -m e2e --include-classes='*BenchmarkTest'
LITHE_BENCH=1 ./kotlin test -m runtime -p jvm --include-classes='*RenderBenchmarkTest'
LITHE_BENCH=1 ./kotlin test -m compiler --include-classes='*CompilerBenchmarkTest'
LITHE_BENCH=1 ./kotlin test -m builder --include-classes='*BuildBenchmarkTest'
```

The first one builds `benchmarks/table`, drives it in headless Chrome and writes the medians and standard deviations to `build/lithe/benchmarks.md`. It
reads these variables too:

| Variable               | Effect                                                                                                          |
|------------------------|-----------------------------------------------------------------------------------------------------------------|
| `LITHE_BENCH_THROTTLE` | Slows the CPU down that many times.                                                                             |
| `LITHE_BENCH_DIST`     | Measures the site in that folder instead, like the same page written with another library. The graphs are skipped. |
| `LITHE_BENCH_PROFILE`  | Prints the functions where the named operation, or `hydration`, spends its time. Point `LITHE_BENCH_DIST` to a build that isn't minified to read their names. |

## Limits

- Comparing these times with another machine isn't possible, and neither is telling what they are on macOS or Linux, where nothing is measured.
- Chrome is the only browser measured, headless.
- Comparing the size of the table pages isn't possible, because the Lithe one also holds the reactivity graphs.
