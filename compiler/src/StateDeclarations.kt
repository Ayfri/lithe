package io.github.ayfri.lithe.compiler

/**
 * The variables Kotlin code declares with `by state()`, `by derived { }`, `by window.scrollY()` or a kept value such as `by window.query("q", "")`, which a
 * binding needs since Kotlin types don't show a delegate. [classes] maps the simple name of a class or `object` to such properties, [objects] names the objects and [topLevel] the variables outside every class. [functions]
 * maps each top-level function to the names its code uses, which tells the [readers] of a state.
 */
class StateDeclarations(
	val classes: Map<String, Set<String>> = emptyMap(),
	val objects: Set<String> = emptySet(),
	val topLevel: Set<String> = emptySet(),
	val functions: Map<String, Set<String>> = emptyMap(),
) {
	/** Classes of the same simple name are one here, so a binding to either is accepted. */
	operator fun plus(other: StateDeclarations) = StateDeclarations(
		(classes.keys + other.classes.keys).associateWith { classes[it].orEmpty() + other.classes[it].orEmpty() },
		objects + other.objects,
		topLevel + other.topLevel,
		(functions.keys + other.functions.keys).associateWith { functions[it].orEmpty() + other.functions[it].orEmpty() },
	)

	/**
	 * The top-level functions that read a state of a top level or of an `object`, or call one that does, wherever each is declared. A component that calls
	 * one follows that state. A function of the same name as another is one with it, so a name that is both is taken for a reader.
	 */
	val readers: Set<String> by lazy {
		val states = topLevel + objects.filter { classes[it].orEmpty().isNotEmpty() }
		val found = HashSet<String>()
		do {
			val more = functions.filter { (name, used) -> name !in found && used.any { it in states || it in found } }.keys
			found += more
		} while (more.isNotEmpty())
		found
	}
}

/** The names [code], the content of a `.kt` file, writes, its comments and strings aside: a KDoc example names no component, `ui.Card()` does. */
fun kotlinNames(code: String): Set<String> =
	KotlinScanner(code, Diagnostics(LitheSource("", code))).identifiers(Span(0, code.length)).mapTo(HashSet()) { code.at(it) }

/** Reads the declarations of [code], the content of a `.kt` file. What doesn't parse is left to the Kotlin compiler. */
fun stateDeclarations(code: String): StateDeclarations {
	val scanner = KotlinScanner(code, Diagnostics(LitheSource("", code)))
	return stateDeclarations(code, scanner, Statements(code, scanner).split(Kotlin(code, Span(0, code.length))))
}

/** The declarations of the top-level [statements] of [text], and of the classes among them. */
internal fun stateDeclarations(text: String, scanner: KotlinScanner, statements: List<Statement>): StateDeclarations {
	val classes = HashMap<String, MutableSet<String>>()
	val objects = HashSet<String>()
	val topLevel = HashSet<String>()
	val functions = HashMap<String, MutableSet<String>>()
	val splitter = Statements(text, scanner)

	fun read(statements: List<Statement>, owner: String?) {
		for (statement in statements) {
			val declaration = statement.declaration
			/** The names its code reads, its KDoc and strings aside: a sentence that names a state doesn't make a reader. */
			if (owner == null) FUNCTION.find(declaration)?.let { function ->
				scanner.references(statement.code.span).mapTo(functions.getOrPut(function.groupValues[1], ::HashSet)) { text.at(it) }
			}
			STATE_VARIABLE.matchAt(declaration, 0)?.let { match ->
				val name = match.groupValues[1]
				if (owner == null) topLevel += name else classes.getOrPut(owner, ::HashSet) += name
			}
			val type = TYPE.matchAt(declaration, 0) ?: continue
			val name = type.groupValues[2]
			if (type.groupValues[1] == "object") objects += name
			/** The body is the brace that ends the declaration, the ones of constructor defaults and supertypes come before it. */
			val open = scanner.braces(statement.code.span).firstOrNull { scanner.closing(it) == statement.code.span.end - 1 } ?: continue
			val body = Span(open + 1, statement.code.span.end - 1)
			read(splitter.split(text.kotlinAt(body)), name)
		}
	}

	read(statements, null)
	return StateDeclarations(classes, objects, topLevel, functions)
}

private val FUNCTION = Regex("^(?:(?:public|private|internal|inline|suspend|operator|infix|tailrec|external)\\s+)*fun\\s+(?:<[^>]*>\\s*)?(?:[\\w.<>?*, ]+\\.)?([A-Za-z_]\\w*)\\s*\\(")

private val STATE_VARIABLE =
	Regex("(?:(?:public|private|internal|protected|override|open|final|lateinit)\\s+)*var\\s+([A-Za-z_]\\w*)[^={]*?\\sby\\s+(?:state\\s*[(<]|derived\\s*[({<]|window\\s*\\.\\s*scroll[XY]\\s*\\(|(?:window\\s*\\.\\s*query|document\\s*\\.\\s*cookie|(?:localStorage|sessionStorage)\\s*\\.\\s*item)\\s*[(<])")
private val TYPE = Regex("(?:(?:public|private|internal|protected|open|final|abstract|sealed|data|inner|enum)\\s+)*(class|object)\\s+([A-Za-z_]\\w*)")
