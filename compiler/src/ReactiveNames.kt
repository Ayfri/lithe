package io.github.ayfri.lithe.compiler

/**
 * The names of a component whose reads can change: props, delegated declarations of the script, and the script functions that read one. A script runs
 * once, so a plain `val` that reads one of them keeps its first value, which is reported as a warning.
 */
internal class ReactiveNames(
	private val text: String,
	private val scanner: KotlinScanner,
	props: List<Prop>,
	private val statements: List<Statement>,
) {
	/** Names declared with `by`, whose type Kotlin can't smart cast. */
	val delegated: Set<String> = props.mapTo(HashSet()) { it.name }.also { names ->
		for (statement in statements) if (DELEGATED.containsMatchIn(statement.declaration)) names += statement.declares
	}

	fun warnings(diagnostics: Diagnostics) {
		val reactive = HashSet(delegated)
		/** A function that reads a reactive name is one too. */
		do {
			val found = statements.filter { it.isFunction() && it.declares.none(reactive::contains) && reads(it.code.span, reactive) != null }
			for (statement in found) reactive += statement.declares
		} while (found.isNotEmpty())

		for (statement in statements) {
			if (DELEGATED.containsMatchIn(statement.declaration)) continue
			val declaration = PLAIN_VAL.find(statement.declaration) ?: continue
			/** The declaration is the end of the statement, which is where the comments and annotations above it stop. */
			val start = statement.code.span.end - statement.declaration.length + declaration.range.last + 1
			val value = scanner.trim(Span(start, statement.code.span.end))
			/** A lambda reads when it is called, which is when the value is current. */
			if (value.start >= value.end || text[value.start] == '{') continue
			val read = reads(value, reactive) ?: continue
			val name = declaration.groupValues[1]
			val message = "`$name` is computed once and doesn't follow `$read`, write `val $name by derived { ... }`"
			diagnostics.warning(statement.code.span, message, DiagnosticCode.ComputedOnce)
		}

		for (statement in statements) {
			for (reference in scanner.references(statement.code.span)) {
				if (name(reference) != "effect") continue
				val open = (reference.end until text.length).firstOrNull { !text[it].isWhitespace() } ?: continue
				if (text[open] == '{') effect(Span(open + 1, scanner.closing(open)), diagnostics)
			}
		}
	}

	/** An effect follows what it reads while it runs, so a value it only reads in a callback never makes it run again. */
	private fun effect(body: Span, diagnostics: Diagnostics) {
		val blocks = scanner.braces(body).map { Span(it, scanner.closing(it)) to callee(it) }
		val onPurpose = blocks.filter { it.second in READS_ON_PURPOSE }.map { it.first }
		val later = blocks.filter { (_, callee) -> callee != null && callee !in SYNCHRONOUS }.map { it.first }
		val references = scanner.references(body)
		/** A value the effect assigns is one it drives, reading it to compute the next one isn't meant to run the effect again. */
		val written = references.filter(::isWrite).mapTo(HashSet(), ::name)
		val reads = references.filter { reference ->
			val name = name(reference)
			name in delegated && name !in written && onPurpose.none { reference.start in it.start..it.end }
		}
		val followed = reads.filter { read -> later.none { read.start in it.start..it.end } }.mapTo(HashSet(), ::name)
		for (read in reads.filter { name(it) !in followed }.distinctBy(::name)) {
			val name = name(read)
			diagnostics.warning(
				read,
				"`$name` is only read in a callback that runs later, so the effect doesn't run again when it changes, read it in the effect: `val current = $name`",
				DiagnosticCode.EffectReadsLater,
			)
		}
	}

	/** The name of what takes the lambda that opens at [brace], `""` for a lambda kept as a value, or null for the braces of a block. */
	private fun callee(brace: Int): String? {
		val end = previous(brace)
		return when (text[end]) {
			')' -> wordEndingAt(previous(opening(end, 0))).takeIf { it !in CONDITIONS }
			'(', ',' -> wordEndingAt(previous(opening(end, 1)))
			'=' -> ""
			else -> wordEndingAt(end).takeIf { it.isNotEmpty() && it !in BLOCK_KEYWORDS }
		}
	}

	/** Scans back from [from] for the `(` that closes the count of open `)`, which starts at [depth]. */
	private fun opening(from: Int, depth: Int): Int {
		var closed = depth
		var index = from
		while (index > 0 && !(text[index] == '(' && --closed == 0)) {
			if (text[index] == ')') closed++
			index--
		}
		return index
	}

	private fun previous(index: Int): Int {
		var end = index - 1
		while (end > 0 && text[end].isWhitespace()) end--
		return end
	}

	private fun wordEndingAt(end: Int): String {
		var start = end + 1
		while (start > 0 && KotlinScanner.isIdentifierPart(text[start - 1])) start--
		return text.substring(start, end + 1)
	}

	/** An assignment, `+=` and `++` included, which doesn't need the effect to run again. */
	private fun isWrite(reference: Span) = WRITE.matchesAt(text, reference.end)

	private fun name(reference: Span) = text.at(reference)

	private fun reads(span: Span, names: Set<String>) = scanner.references(span).map(::name).firstOrNull { it in names }

	private fun Statement.isFunction() = FUNCTION.containsMatchIn(declaration)

	private companion object {
		val DELEGATED = Regex("^[^{=]*\\b(?:val|var)\\s+[^={]*?\\sby\\b")
		val PLAIN_VAL = Regex("^\\s*(?:(?:private|internal)\\s+)?val\\s+([A-Za-z_]\\w*)\\s*(?::[^=]*)?=")
		val FUNCTION = Regex("^\\s*(?:(?:private|internal|inline|suspend|operator|infix)\\s+)*fun\\b")
		val WRITE = Regex("\\s*(?:=(?!=)|[-+*/%]=|\\+\\+|--)")
		val CONDITIONS = setOf("if", "for", "while", "when", "catch")
		val BLOCK_KEYWORDS = setOf("else", "try", "finally", "do", "when")
		val READS_ON_PURPOSE = setOf("untracked", "onDispose")

		/** The functions of the standard library that call their lambda before they return. */
		val SYNCHRONOUS = (
			"let run with apply also takeIf takeUnless repeat use forEach forEachIndexed onEach map mapIndexed mapNotNull flatMap filter filterNot " +
				"filterIndexed any all none count find findLast first firstOrNull last lastOrNull single singleOrNull indexOfFirst indexOfLast sumOf maxOf " +
				"minOf maxByOrNull minByOrNull maxOfOrNull minOfOrNull sortedBy sortedByDescending distinctBy groupBy associate associateBy associateWith " +
				"partition fold reduce takeWhile dropWhile getOrElse getOrPut joinToString buildString buildList buildMap buildSet runCatching"
			).split(' ').toSet()
	}
}
