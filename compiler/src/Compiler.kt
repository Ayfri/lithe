package io.github.ayfri.lithe.compiler

/**
 * [constants] are the names of the `const val` declarations the module sees, which style blocks inline. [module] keeps the scope classes of two modules
 * apart when their components have the same path. [states] is the variables of the `.kt` files that bindings can write. Without [comments] the HTML
 * comments of the markup are left out of the page. [sourceMaps] tells where the generated Kotlin comes from, which slows the compilation. [components]
 * is the [componentIndex] of the build, without which no component receives other attributes than its props. With [devLiterals] the Kotlin reads the
 * texts and attribute values of the markup and the CSS of its style block from tables given at runtime, so an edit of them alone leaves it as it was. With
 * [perRequest] a server renders the page each time it is asked for, so what an `@await` shows is fresh and the browser doesn't load it again,
 * and the Kotlin of its routes gives the components plain values.
 */
class CompileOptions(
	val constants: Set<String> = emptySet(),
	val module: String = "",
	val states: StateDeclarations = StateDeclarations(),
	val comments: Boolean = true,
	val sourceMaps: Boolean = false,
	val components: Map<String, ComponentProps?> = emptyMap(),
	val devLiterals: Boolean = false,
	val perRequest: Boolean = false,
)

/** The tables of the Kotlin of a component compiled with [CompileOptions.devLiterals]: [component] names them, each platform numbers its own. */
class DevLiterals(val component: String, val js: List<String>, val jvm: List<String>)

/**
 * The Kotlin of a component: [js] runs in the browser and [jvm] renders it at build time. [stylesheet] names the property of [jvm] that holds the CSS,
 * and [css] is that CSS with each constant the Kotlin compiler inlines written `${NAME}`, both null without a style block. [client] tells what it asks of
 * the browser, and [island] holds the code that gives it its props from a server render when it can be hydrated alone, see [ClientUse.candidate]. [jsMap]
 * and [jvmMap] tell where the lines of [js] and [jvm] come from, null without source maps. [literals] is null unless the options ask for them.
 */
class CompiledComponent(
	val js: String,
	val jvm: String,
	val stylesheet: String?,
	val css: String?,
	val client: ClientUse,
	val island: IslandCode?,
	val jsMap: SourceMap?,
	val jvmMap: SourceMap?,
	val literals: DevLiterals?,
)

/** [component] is null when [diagnostics] holds an error, warnings alone don't stop the compilation. */
class CompileResult(val diagnostics: List<Diagnostic>, val component: CompiledComponent?)

/** Compiles a `.lithe` file to the Kotlin of both platforms. */
fun compile(source: LitheSource, options: CompileOptions = CompileOptions()): CompileResult {
	val parsed = parse(source, options.states, options.comments, options.components)
	if (parsed.diagnostics.any { !it.warning }) return CompileResult(parsed.diagnostics, null)

	val file = parsed.file
	val diagnostics = Diagnostics(source)
	parsed.diagnostics.forEach(diagnostics::add)
	val scanner = KotlinScanner(source.content, diagnostics)
	val script = parsed.script
	val browser = BrowserCode(source.content, scanner, file.imports, file.props, script, diagnostics)
	/** The JVM output replaces the type of a rest prop, and the type and default of a composable one, so they may use browser APIs. */
	for (prop in file.props.filterNot { it.rest || isComposableType(it.type.code) }) {
		val cause = browser.cause(prop.type.span) ?: prop.default?.let { browser.cause(it.span) } ?: continue
		diagnostics.error(prop.span, "a prop that uses the browser API `$cause` isn't possible yet because static rendering has no browser types")
	}
	val names = ReactiveNames(source.content, scanner, file.props, script)
	names.warnings(diagnostics)
	lint(source, file, script, diagnostics)
	lintUniqueIds(source.content, scanner, file, script, diagnostics)
	val stylesheet = if (file.styles.isEmpty()) null
	else StyleCompiler(source.content, scanner, diagnostics, options.constants, scopeClass("${options.module}/${source.id}")).compile(file.styles)
	if (diagnostics.hasErrors) return CompileResult(diagnostics.list, null)
	if (stylesheet != null) lintStyles(source, file.markup, stylesheet, diagnostics)

	val component = "${options.module}/${source.id}".takeIf { options.devLiterals }
	val client = clientUse(source, file, script, scanner, browser, stylesheet, options)
	val island = qualified(source.packageName, source.componentName).takeIf { client.candidate }
	val (js, jvm) = listOf(Platform.Js, Platform.Jvm).map {
		val emitter = Emitter(it, source, file, script, scanner, browser, names, stylesheet, diagnostics, options.sourceMaps, component, island, options.perRequest)
		val code = emitter.emit()
		(if (options.sourceMaps) mapped(code, source) else code to null) to emitter.literals
	}
	if (diagnostics.hasErrors) return CompileResult(diagnostics.list, null)
	val styles = stylesheet?.let { stylesName(source) }
	val (jsCode, jsMap) = js.first
	val (jvmCode, jvmMap) = jvm.first
	val literals = component?.let { DevLiterals(it, js.second, jvm.second) }
	val islandCode = island?.let { islandCode(source, file, browser) }
	return CompileResult(diagnostics.list, CompiledComponent(jsCode, jvmCode, styles, stylesheet?.css, client, islandCode, jsMap, jvmMap, literals))
}
