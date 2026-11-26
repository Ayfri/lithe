package io.github.ayfri.lithe.compiler

/** A top-level statement of `<script compose>`, [declares] holds the names it declares. */
class Statement(val code: Kotlin, val declares: List<String>) {
	/** True for a call of [function] with a block: `mount { }` or `effect(key) { }`. */
	fun calls(function: String) = Regex("$function\\s*[({]").matchesAt(stripPrefix(code.code), 0)
}

/** Splits the script into statements where Kotlin ends them: at a new line, unless one of the two lines shows that the statement goes on. */
internal class Statements(private val text: String, private val scanner: KotlinScanner) {
	fun split(chunk: Kotlin): List<Statement> {
		val spans = ArrayList<Span>()
		for (line in scanner.splitTopLevel(chunk.span, '\n').filter { it.start < it.end }) {
			val previous = spans.lastOrNull()
			if (previous != null && continues(previous, line)) spans[spans.lastIndex] =
				Span(previous.start, line.end) else spans += line
		}
		return spans.map {
			Statement(
				Kotlin(text.substring(it.start, it.end), it),
				declaredNames(text.substring(it.start, it.end))
			)
		}
	}

	private fun continues(previous: Span, line: Span): Boolean {
		val before = text.substring(previous.start, previous.end)
		/** Comments and annotations on their own lines belong to the statement that follows. */
		return stripPrefix(before).isEmpty() || CONTINUES.matchesAt(
			text,
			line.start
		) || OPEN_END.containsMatchIn(before.replace(TRAILING_COMMENT, ""))
	}

	/**
	 * The cleanup lambda of a `mount`, `effect` or `@this` block sits on its own line, which Kotlin reads as a lambda passed to the line before. The `;`
	 * this inserts keeps it a value: [code] is the block's code and [body] the span of what is inside its braces.
	 */
	fun separateCleanup(code: Kotlin, body: Span): String {
		val lines = scanner.splitTopLevel(body, '\n')
			.filter { it.start < it.end && stripPrefix(text.substring(it.start, it.end)).isNotEmpty() }
		val last = lines.lastOrNull() ?: return code.code
		if (lines.size < 2 || text[last.start] != '{') return code.code
		val offset = last.start - code.span.start
		return code.code.take(offset) + ";" + code.code.substring(offset)
	}

	/** [separateCleanup] for a `mount` or `effect` statement, whose block is the lambda that ends it. */
	fun separateCleanup(statement: Statement): String {
		val span = statement.code.span
		val open = (span.start until span.end).firstOrNull { text[it] == '{' && scanner.closing(it) == span.end - 1 }
			?: return statement.code.code
		return separateCleanup(statement.code, scanner.trim(Span(open + 1, span.end - 1)))
	}

	private companion object {
		val CONTINUES =
			Regex("(?:\\.|\\?\\.|\\?:|&&|\\|\\||\\{|->|else\\b|catch\\b|finally\\b|where\\b|get\\s*\\(|set\\s*\\(|(?:private|internal|protected)\\s+set\\b)")
		val OPEN_END = Regex("(?:=|->|(?<!\\+)\\+|(?<!-)-|(?<!/\\*)\\*|(?<![*/])/|%|&&|\\|\\||\\?:|,|\\.|\\bby)\\s*$")
		val TRAILING_COMMENT = Regex("(?://[^\"'\\n]*|/\\*(?:(?!\\*/)[\\s\\S])*\\*/)\\s*$")
	}
}

private val PREFIX = Regex("(?:\\s*(?://[^\\n]*|/\\*[\\s\\S]*?\\*/|@[\\w.:]+(?:\\((?:[^()]|\\([^()]*\\))*\\))?))*\\s*")
private val DECLARATION = Regex(
	"(?:(?:public|private|internal|protected|open|final|abstract|sealed|data|value|inline|suspend|operator|infix|tailrec|const|lateinit|enum|annotation|inner)\\s+)*" +
		"(val|var|fun|class|object|interface|typealias)\\b\\s*([\\s\\S]*)",
)
private val NAME = Regex("`[^`]+`|[A-Za-z_]\\w*")
private val TYPE_PARAMETERS = Regex("^<(?:[^<>]|<(?:[^<>]|<[^<>]*>)*>)*>\\s*")

/** The code without the comments and annotations in front of it. */
private fun stripPrefix(code: String) = code.substring(PREFIX.matchAt(code, 0)?.value?.length ?: 0)

private fun declaredNames(code: String): List<String> {
	val (keyword, rest) = DECLARATION.matchAt(stripPrefix(code), 0)?.destructured ?: return emptyList()
	val names = when {
		keyword == "fun" -> listOf(rest.replace(TYPE_PARAMETERS, "").substringBefore('(').substringAfterLast('.'))
		(keyword == "val" || keyword == "var") && rest.startsWith('(') -> rest.drop(1).substringBefore(')').split(',')
		else -> listOf(rest)
	}
	return names.mapNotNull { NAME.find(it.replace(TYPE_PARAMETERS, ""))?.value?.trim('`') }
}
