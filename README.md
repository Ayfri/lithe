# Lithe

Lithe is a web UI library where Kotlin and HTML live together in `.lithe` component files, in the spirit of single-file components. Components compile to
Compose, so they run on the Compose runtime and fit in the existing Compose ecosystem, Kobweb included.

The goals:

- **Clean output**: pages are pre-rendered to plain HTML/CSS at build time, then hydrated by a small Kotlin/JS bundle only where they are interactive.
- **Light runtime**: the client ships the Compose runtime and a thin DOM layer, nothing else.
- **Fast feedback**: editing a component shows up in the browser almost instantly.

Lithe is at an early stage: the project structure and the core decisions are in place, the `.lithe` syntax is being designed.

## Build

The project uses the [Kotlin toolchain](https://github.com/JetBrains/amper), the wrappers are committed, so nothing needs to be installed besides a shell.

```shell
./kotlin build   # compile every module
./kotlin test    # run the tests
```

On Windows, use `.\kotlin.bat` instead of `./kotlin`.

## Documentation

See [`docs/`](docs/README.md).
