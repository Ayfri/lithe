package io.github.ayfri.lithe.compiler

/** Reads the content of `<script compose>`: imports, props, and the rest as verbatim Kotlin chunks, brackets and strings never split a line. */
class ScriptParser(private val text: String, private val scanner: KotlinScanner, private val diagnostics: Diagnostics) {
	class Script(val imports: List<Import>, val props: List<Prop>, val chunks: List<Kotlin>)

	fun parse(span: Span): Script {
		val imports = ArrayList<Import>()
		val props = ArrayList<Prop>()
		val chunks = ArrayList<Kotlin>()
		var run: Span? = null
		var seenCode = false
		fun flush() {
			run?.let { chunks += Kotlin(text.substring(it.start, it.end), it) }
			run = null
		}

		val lines = scanner.splitTopLevel(span, '\n').filter { it.start < it.end }
		for ((index, line) in lines.withIndex()) {
			val head = PROP.matchAt(text, line.start)
			when {
				IMPORT.matchAt(text, line.start) != null -> {
					flush()
					if (seenCode) diagnostics.error(line, "imports go at the top of `<script compose>`") else imports += import(line)
				}
				PACKAGE.matchAt(text, line.start) != null -> {
					flush()
					diagnostics.error(line, "`package` isn't possible in `<script compose>` because the package comes from the folder of the file")
				}
				head != null -> {
					flush()
					seenCode = true
					props += parseProp(line, head) ?: continue
					lines.getOrNull(index + 1)?.let { next ->
						if (CONTINUATION.matchAt(text, next.start) != null) {
							diagnostics.error(next, "the default value continues on the next line, wrap it in parentheses")
						}
					}
				}
				PROP_START.matchAt(text, line.start) != null -> {
					flush()
					diagnostics.error(line, "a prop is written `prop val name: Type`, its name an identifier")
				}
				else -> {
					if (!COMMENTS.matches(text.substring(line.start, line.end))) seenCode = true
					checkNestedProps(line)
					run = Span(run?.start ?: line.start, line.end)
				}
			}
		}
		flush()
		return Script(imports, props, chunks)
	}

	private fun import(line: Span): Import {
		val path = text.substring(line.start, line.end).removePrefix("import").substringBefore("//").substringBefore("/*").trim().removeSuffix(";").trim()
		val alias = path.substringAfter(" as ", "").trim()
		return Import(Kotlin(text.substring(line.start, line.end), line), alias.ifEmpty { path.substringAfterLast('.') })
	}

	private fun parseProp(line: Span, head: MatchResult): Prop? {
		val colon = head.range.last + 1
		if (colon >= line.end || text[colon] != ':') {
			diagnostics.error(line, "a prop needs a type, write `prop val name: Type`")
			return null
		}
		val parts = scanner.splitTopLevel(Span(colon + 1, line.end), '=')
		val default = parts.getOrNull(1)?.let { kotlin(Span(it.start, line.end)) }
		return Prop(head.groupValues[3], kotlin(parts[0]), default, head.groupValues[1] == "var", line)
	}

	private fun kotlin(span: Span) = Kotlin(text.substring(span.start, span.end), span)

	private fun checkNestedProps(line: Span) {
		val inString = scanner.stringLineRanges(line).map { it.start }.toSet()
		for (match in NESTED_PROP.findAll(text.substring(line.start, line.end))) {
			val lineStart = line.start + match.range.first + 1
			if (lineStart in inString) continue
			val start = lineStart + match.value.indexOf("prop") - 1
			diagnostics.error(Span(start, start + 4), "props are declared at the top level")
		}
	}

	private companion object {
		val COMMENTS = Regex("(?:\\s*(?://[^\\n]*|/\\*[\\s\\S]*?\\*/))*\\s*")
		val IMPORT = Regex("import[ \\t]+")
		val PACKAGE = Regex("package[ \\t]+")
		val PROP = Regex("prop[ \\t]+(val|var)[ \\t]+(`?)([A-Za-z_]\\w*)\\2[ \\t]*")
		val PROP_START = Regex("prop[ \\t]+(?:val|var)\\b")
		val NESTED_PROP = Regex("\\n[ \\t]*prop[ \\t]+(?:val|var)[ \\t]")
		val CONTINUATION = Regex("\\?\\.|\\?:|\\.|&&|\\|\\||==|!=|[-+*%<>]|/(?![/*])")
	}
}
