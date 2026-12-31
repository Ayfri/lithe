package io.github.ayfri.lithe.compiler

/** A top-level statement of `<script kotlin>`, [declares] holds the names it declares. */
class Statement(val code: Kotlin, val declares: List<String>) {
	/** The code without the comments and annotations in front of it. */
	val declaration by lazy { stripPrefix(code.code) }

	/** True for a call of [function] with a block: `mount { }`. */
	fun calls(function: String) = declaration.startsWith(function) && declaration.drop(function.length).trimStart().startsWith('{')
}

/** Splits the script into statements where Kotlin ends them: at a new line, unless one of the two lines shows that the statement goes on. */
internal class Statements(private val text: String, private val scanner: KotlinScanner) {
	/** Each line is read once: reading the statement so far again for every line took 55 ms on 1,000 lines of comments. */
	fun split(chunk: Kotlin): List<Statement> {
		val spans = ArrayList<Span>()
		/** The comment and annotation lines that wait for their code, which tells whether they open a statement or sit inside one. */
		var waiting: Span? = null
		var code = ""
		for (line in scanner.splitTopLevel(chunk.span, '\n').filter { it.start < it.end }) {
			val written = text.at(line)
			if (stripPrefix(written).isEmpty()) {
				waiting = Span(waiting?.start ?: line.start, line.end)
				continue
			}
			val previous = spans.lastOrNull()
			val goesOn = previous != null && (CONTINUES.matchesAt(text, line.start) || OPEN_END.containsMatchIn(code.replace(TRAILING_COMMENT, "")))
			if (goesOn) spans[spans.lastIndex] = Span(previous.start, line.end)
			else spans += Span(waiting?.start ?: line.start, line.end)
			waiting = null
			code = written
		}
		waiting?.let { spans += it }
		return spans.map { span -> text.kotlinAt(span).let { Statement(it, declaredNames(it.code)) } }
	}

	private companion object {
		val CONTINUES =
			Regex("(?:\\.|\\?\\.|\\?:|&&|\\|\\||\\{|->|else\\b|catch\\b|finally\\b|where\\b|get\\s*\\(|set\\s*\\(|(?:private|internal|protected)\\s+set\\b)")
		val OPEN_END = Regex("(?:=|->|(?<!\\+)\\+|(?<!-)-|(?<!/\\*)\\*|(?<![*/])/|%|&&|\\|\\||\\?:|,|\\.|\\bby)\\s*$")
		val TRAILING_COMMENT = Regex("(?://[^\"'\\n]*|/\\*(?:(?!\\*/)[\\s\\S])*\\*/)\\s*$")
	}
}

/** Possessive, since Java matches a repeated group by recursion, which a long commented out section overflowed. */
private val PREFIX = Regex("(?:\\s*(?://[^\\n]*|/\\*[\\s\\S]*?\\*/|@[\\w.:]+(?:\\((?:[^()]++|\\([^()]*\\))*+\\))?))*+\\s*")
private val DECLARATION = Regex(
	"(?:(?:public|private|internal|protected|open|final|abstract|sealed|data|value|inline|suspend|operator|infix|tailrec|const|lateinit|enum|annotation|inner)\\s+)*" +
		"(val|var|fun|class|object|interface|typealias)\\b\\s*([\\s\\S]*)",
)
private val NAME = Regex("`[^`]+`|[A-Za-z_]\\w*")
/** Possessive, like [PREFIX]. */
private val TYPE_PARAMETERS = Regex("^<(?:[^<>]++|<(?:[^<>]++|<[^<>]*+>)*+>)*+>\\s*")

/** The code without the comments and annotations in front of it. */
internal fun stripPrefix(code: String) = code.substring(PREFIX.matchAt(code, 0)?.value?.length ?: 0)

private fun declaredNames(code: String): List<String> {
	val (keyword, rest) = DECLARATION.matchAt(stripPrefix(code), 0)?.destructured ?: return emptyList()
	val names = when {
		keyword == "fun" -> listOf(rest.replace(TYPE_PARAMETERS, "").substringBefore('(').substringAfterLast('.'))
		(keyword == "val" || keyword == "var") && rest.startsWith('(') -> rest.drop(1).substringBefore(')').split(',')
		else -> listOf(rest)
	}
	return names.mapNotNull { NAME.find(it.replace(TYPE_PARAMETERS, ""))?.value?.trim('`') }
}
