# Lithe for IntelliJ IDEA

<!-- Plugin description -->
Support for <code>.lithe</code> single-file components: Kotlin, HTML and scoped CSS in one file, compiled to a small fine-grained runtime.

<ul>
	<li>Errors and warnings of the Lithe compiler as you type.</li>
	<li>Completion of components, props, attributes, events, directives and Kotlin names, with their imports.</li>
	<li>Documentation on hover, from MDN for HTML, CSS and browser APIs and from the Kotlin standard library.</li>
	<li>Go to definition, find usages, rename, inlay hints, signature help, quick fixes, structure view, folding and code lenses.</li>
	<li>Syntax highlighting of the markup, the <code>&lt;script kotlin&gt;</code> block and the styles.</li>
</ul>

The plugin runs the Lithe language server with the runtime of the IDE, so no JDK has to be set up. It needs an IDE with the language server API: IntelliJ IDEA
2026.3 or newer and the other JetBrains IDEs of that version, not the open source builds or Android Studio.
<!-- Plugin description end -->

## Build

The Kotlin toolchain of the repository can't build an IntelliJ plugin, so this is a Gradle project of its own, on a JDK 17 or newer in `JAVA_HOME`:

```shell
./gradlew buildPlugin    # build/distributions/lithe-intellij-<version>.zip
./gradlew verifyPlugin   # the Plugin Verifier, -PverifierIde=<installation folder> checks an IDE that is installed
./gradlew runIde         # an IDE with the plugin, -PideProject=<folder> and -PideFile=<file> open a project and a file of it
```

`buildPlugin` runs `kotlin package -m lsp -f executable-jar` and puts the server jar in `server/` of the plugin, and copies the grammar of `../vscode` into
`textmate/lithe/`. See the [editors documentation](https://lithe.ayfri.com/docs/tooling/editors) for what the plugin does.
