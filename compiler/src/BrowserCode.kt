package io.github.ayfri.lithe.compiler

/**
 * Finds the code that only runs in the browser, which the JVM output used for static rendering leaves out: `mount` and `effect`, and every statement that
 * uses a browser API, directly or through another statement left out. A browser API is a name imported from a browser package, a global of Kotlin/JS or
 * a fully qualified name of a browser package.
 *
 * It reads one file, so a helper of a `src@js` file isn't seen as browser code: the Kotlin compiler reports it when static code uses it.
 */
internal class BrowserCode(
	private val text: String,
	private val scanner: KotlinScanner,
	imports: List<Import>,
	props: List<Prop>,
	statements: List<Statement>,
	diagnostics: Diagnostics,
) {
	/** Why a name isn't available during static rendering: the browser name it comes from. */
	private val unavailable = HashMap<String, String>()

	/** The statements of the JVM output, [standIns] included. */
	val kept: Set<Statement>

	/**
	 * What the JVM output writes instead of the statements that follow a value of the page, see [BrowserValues], and of the declarations of composables,
	 * which hold nothing there but have to exist since the markup and props name them.
	 */
	val standIns: Map<Statement, String> = imports.mapTo(HashSet()) { it.path }.let { paths ->
		statements.mapNotNull { statement ->
			val standIn = composableDeclaration(statement)?.let { "$it: Any? = null" } ?: BrowserValues.standIn(statement, paths)
			standIn?.let { statement to it }
		}.toMap()
	}

	/** The imports the JVM output leaves out. */
	val browserImports: Set<Import> = imports.filterTo(HashSet()) { isBrowserPackage(it.path) }

	init {
		for (import in browserImports) {
			if (import.simpleName == "*") {
				diagnostics.error(import.code.span, "a star import of a browser package isn't possible because the compiler can't tell which names it brings")
			} else unavailable[import.simpleName] = import.simpleName
		}
		/** A prop or a declaration of the script with the name of one of them hides it, and so does an import from elsewhere for a global: `shop.Date`. */
		val declared = props.mapTo(HashSet()) { it.name } + statements.flatMap { it.declares }
		for (global in GLOBALS - declared - imports.map { it.simpleName }.toSet()) unavailable.putIfAbsent(global, global)
		for (function in BROWSER_FUNCTIONS - declared) unavailable.putIfAbsent(function, function)

		val remaining = statements.filterTo(LinkedHashSet()) { statement ->
			if (statement in standIns) return@filterTo true
			val cause = BROWSER_BLOCKS.firstOrNull(statement::calls) ?: cause(statement.code.span)
			cause?.also { drop(statement, it) } == null
		}
		/** A statement that uses a dropped declaration is dropped too, until nothing changes. */
		do {
			val dependents = remaining.filterNot { it in standIns }.mapNotNull { statement -> cause(statement.code.span)?.let { statement to it } }
			for ((statement, cause) in dependents) {
				remaining -= statement
				drop(statement, cause)
			}
		} while (dependents.isNotEmpty())
		kept = remaining
	}

	private fun drop(statement: Statement, cause: String) {
		for (name in statement.declares) unavailable[name] = cause
	}

	/** The browser name behind the first unavailable name [span] uses, names in [locals] shadow the others. */
	fun cause(span: Span, locals: Set<String> = emptySet()): String? {
		for (reference in scanner.references(span)) {
			val name = text.at(reference)
			if (name in locals) continue
			unavailable[name]?.let { return it }
			if (QUALIFIED.matchesAt(text, reference.start)) return name
		}
		return null
	}

	private companion object {
		/** Compose HTML only exists in the browser, so a component that mounts a composable keeps it out of static rendering. */
		val BROWSER_PACKAGES = listOf(
			"web.", "js.", "org.w3c.", "kotlinx.browser.", "kotlinx.dom.", "kotlin.js.", "seskar.",
			"org.jetbrains.compose.web.", "io.github.ayfri.lithe.compose.", "io.github.ayfri.lithe.dom.",
		)

		/** The runtime functions that only the browser output has. */
		val BROWSER_FUNCTIONS = setOf("mount", "effect")

		/** `onDispose` exists on the JVM but means nothing there, since nothing ever disposes during static rendering. */
		val BROWSER_BLOCKS = listOf("onDispose")

		/** Names Kotlin/JS gives without an import. */
		val GLOBALS = setOf("console", "js", "jsTypeOf", "undefined", "Promise", "Date", "JSON")
		val QUALIFIED = Regex("(?:web|js|org\\.w3c|kotlinx\\.browser)\\.[a-z]\\w*\\.")

		fun isBrowserPackage(path: String) = BROWSER_PACKAGES.any(path::startsWith)
	}
}
