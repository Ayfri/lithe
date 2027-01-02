package io.github.ayfri.lithe.compiler

/** Reads the content of `<script kotlin>`: imports, props, and the rest as verbatim Kotlin chunks, brackets and strings never split a line. */
class ScriptParser(private val text: String, private val scanner: KotlinScanner, private val diagnostics: Diagnostics) {
	/** [suppressions] are the ones of `@file:Suppress`, whose names of Kotlin are [kotlinSuppressed], and of the props: a statement keeps its own. */
	class Script(
		val imports: List<Import>,
		val props: List<Prop>,
		val chunks: List<Kotlin>,
		val suppressions: List<Suppression>,
		val kotlinSuppressed: List<String>,
		val annotations: List<Span>,
	)

	fun parse(span: Span): Script {
		val imports = ArrayList<Import>()
		val props = ArrayList<Prop>()
		val chunks = ArrayList<Kotlin>()
		val suppressions = ArrayList<Suppression>()
		val kotlinSuppressed = ArrayList<String>()
		val annotations = ArrayList<Span>()
		val reader = SuppressReader(text, scanner, diagnostics)
		/** The `@Suppress` of the next prop. */
		var suppressed = emptyList<SuppressReader.Annotation>()
		var run: Span? = null
		var seenCode = false
		fun flush() {
			run?.let { chunks += text.kotlinAt(it) }
			run = null
		}

		val lines = scanner.splitTopLevel(span, '\n').filter { it.start < it.end }
		for ((index, written) in lines.withIndex()) {
			var line = written
			if (text.startsWith("@file:Suppress", line.start)) {
				val annotation = reader.read(line.start) ?: continue
				flush()
				if (seenCode) diagnostics.error(line, "`@file:Suppress` goes at the top of `<script kotlin>`")
				annotations += annotation.span
				suppressions += Suppression(annotation.rules, null)
				kotlinSuppressed += annotation.others
				line = scanner.trim(Span(annotation.span.end, line.end))
				if (line.start >= line.end) continue
			} else if (text.startsWith("@Suppress", line.start) && beforeProp(lines, index)) {
				flush()
				while (text.startsWith("@Suppress", line.start)) {
					val annotation = reader.read(line.start) ?: break
					annotations += annotation.span
					suppressed += annotation
					line = scanner.trim(Span(annotation.span.end, line.end))
				}
				if (line.start >= line.end) continue
			}
			val head = PROP.matchAt(text, line.start)
			when {
				IMPORT.matchAt(text, line.start) != null -> {
					flush()
					if (seenCode) diagnostics.error(line, "imports go at the top of `<script kotlin>`") else imports += import(line)
				}
				PACKAGE.matchAt(text, line.start) != null -> {
					flush()
					diagnostics.error(line, "`package` isn't possible in `<script kotlin>` because the package comes from the folder of the file")
				}
				head != null -> {
					flush()
					seenCode = true
					for (annotation in suppressed) suppressions += Suppression(annotation.rules, Span(annotation.span.start, line.end))
					suppressed = emptyList()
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
					if (!COMMENTS.matches(text.at(line))) seenCode = true
					checkNestedProps(line)
					run = Span(run?.start ?: line.start, line.end)
				}
			}
		}
		flush()
		return Script(imports, props, chunks, suppressions, kotlinSuppressed, annotations)
	}

	/** Whether the annotations of the line at [index] are those of a prop, on that line or under it, after other annotations and comments. */
	private fun beforeProp(lines: List<Span>, index: Int): Boolean {
		for (line in lines.drop(index)) {
			val rest = stripPrefix(text.at(line))
			if (rest.isNotEmpty()) return PROP_START.matchesAt(rest, 0)
		}
		return false
	}

	private fun import(line: Span): Import {
		val written = text.at(line).removePrefix("import").substringBefore("//").substringBefore("/*").trim().removeSuffix(";").trim()
		val path = written.substringBefore(" as ").trim()
		val alias = written.substringAfter(" as ", "").trim()
		return Import(text.kotlinAt(line), path, alias.ifEmpty { path.substringAfterLast('.') })
	}

	private fun parseProp(line: Span, head: MatchResult): Prop? {
		val colon = head.range.last + 1
		if (colon >= line.end || text[colon] != ':') {
			diagnostics.error(line, "a prop needs a type, write `prop val name: Type`")
			return null
		}
		/** Without the comment that ends the line, which a type read on its own, by an island or a rest prop, would hold. */
		val declared = scanner.withoutTrailingComment(Span(colon + 1, line.end))
		val parts = scanner.splitTopLevel(declared, '=')
		val default = parts.getOrNull(1)?.let { text.kotlinAt(Span(it.start, declared.end)) }
		val rest = head.value.startsWith('*')
		return Prop(head.groupValues[3], text.kotlinAt(parts[0]), default, head.groupValues[1] == "var", line, rest)
	}

	private fun checkNestedProps(line: Span) {
		val inString = scanner.stringLineRanges(line).map { it.start }.toSet()
		for (match in NESTED_PROP.findAll(text.at(line))) {
			val lineStart = line.start + match.range.first + 1
			if (lineStart in inString) continue
			val start = lineStart + match.value.indexOf("prop") - 1
			diagnostics.error(Span(start, start + 4), "props are declared at the top level")
		}
	}

	private companion object {
		/** Possessive, since Java matches a repeated group by recursion, which a long row of comments overflowed. */
		val COMMENTS = Regex("(?:\\s*(?://[^\\n]*|/\\*[\\s\\S]*?\\*/))*+\\s*")
		val IMPORT = Regex("import[ \\t]+")
		val PACKAGE = Regex("package[ \\t]+")
		val PROP = Regex("(?:\\*[ \\t]*)?prop[ \\t]+(val|var)[ \\t]+(`?)([A-Za-z_]\\w*)\\2[ \\t]*")
		val PROP_START = Regex("(?:\\*[ \\t]*)?prop[ \\t]+(?:val|var)\\b")
		val NESTED_PROP = Regex("\\n[ \\t]*(?:\\*[ \\t]*)?prop[ \\t]+(?:val|var)[ \\t]")
		/** What continues an expression from the line before, a `*prop` doesn't. */
		val CONTINUATION = Regex("(?!\\*[ \\t]*prop\\b)(?:\\?\\.|\\?:|\\.|&&|\\|\\||==|!=|[-+*%<>]|/(?![/*]))")
	}
}
