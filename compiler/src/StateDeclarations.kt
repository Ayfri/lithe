package io.github.ayfri.lithe.compiler

/**
 * What Kotlin code declares with `by state()`, which a binding needs since Kotlin types don't show a delegate. [classes] maps the simple name of a class or
 * `object` to its state properties, [objects] names the objects and [topLevel] the state variables outside every class.
 */
class StateDeclarations(
	val classes: Map<String, Set<String>> = emptyMap(),
	val objects: Set<String> = emptySet(),
	val topLevel: Set<String> = emptySet(),
) {
	/** Classes of the same simple name are one here, so a binding to either is accepted. */
	operator fun plus(other: StateDeclarations) = StateDeclarations(
		(classes.keys + other.classes.keys).associateWith { classes[it].orEmpty() + other.classes[it].orEmpty() },
		objects + other.objects,
		topLevel + other.topLevel,
	)
}

/** Reads the declarations of [code], the content of a `.kt` file or of a `<script kotlin>` chunk. What doesn't parse is left to the Kotlin compiler. */
fun stateDeclarations(code: String): StateDeclarations {
	val silent = Diagnostics(LitheSource("", code))
	val scanner = KotlinScanner(code, silent)
	val statements = Statements(code, scanner)
	var found = StateDeclarations()

	fun read(span: Span, owner: String?) {
		for (statement in statements.split(Kotlin(code.substring(span.start, span.end), span))) {
			val text = statement.declaration
			STATE_VARIABLE.matchAt(text, 0)?.let { match ->
				val name = match.groupValues[1]
				found += if (owner == null) StateDeclarations(topLevel = setOf(name)) else StateDeclarations(mapOf(owner to setOf(name)))
			}
			val type = TYPE.matchAt(text, 0) ?: continue
			val name = type.groupValues[2]
			if (type.groupValues[1] == "object") found += StateDeclarations(objects = setOf(name))
			/** The body is the brace that ends the declaration, the ones of constructor defaults and supertypes come before it. */
			val open = scanner.braces(statement.code.span).firstOrNull { scanner.closing(it) == statement.code.span.end - 1 } ?: continue
			read(Span(open + 1, statement.code.span.end - 1), name)
		}
	}

	read(Span(0, code.length), null)
	return found
}

private val STATE_VARIABLE = Regex("(?:(?:public|private|internal|protected|override|open|final|lateinit)\\s+)*var\\s+([A-Za-z_]\\w*)[^={]*?\\sby\\s+state\\s*[(<]")
private val TYPE = Regex("(?:(?:public|private|internal|protected|open|final|abstract|sealed|data|inner|enum)\\s+)*(class|object)\\s+([A-Za-z_]\\w*)")
