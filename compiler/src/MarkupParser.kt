package io.github.ayfri.lithe.compiler

import io.github.ayfri.lithe.compiler.KotlinScanner.Companion.isIdentifierPart
import io.github.ayfri.lithe.compiler.KotlinScanner.Companion.isIdentifierStart

private val SUPPRESS = Regex("@(?:file:)?Suppress[ \\t]*\\(")
private val SCRIPT_START = Regex("<script[\\t\\n\\u000C\\r />]", RegexOption.IGNORE_CASE)

/**
 * `<!--` then `<script` without `-->` between, after which a browser doesn't end the script at `</script>`, unlike this parser. One regex for both
 * takes seconds on thousands of `<!--`.
 */
private fun escapesTwice(script: String) =
	script.split("-->").any { part -> part.indexOf("<!--").let { it >= 0 && SCRIPT_START.containsMatchIn(part.substring(it)) } }

/**
 * Parses a whole `.lithe` text by recursive descent. The same character means different things in text, in a tag and in a quoted value, so there is
 * no token lexer: each mode reads the characters it needs. Errors are reported where they happen and parsing goes on, except after a Kotlin fragment
 * that never closes, which ends it.
 */
class MarkupParser(source: LitheSource, diagnostics: Diagnostics) : Cursor(source.content, diagnostics) {
	private class Head(val attributes: List<Attribute>, val selfClosing: Boolean)

	private class Body(val params: Kotlin?, val children: List<Node>, val start: Int)

	private val scanner = KotlinScanner(text, diagnostics)
	private val openTags = ArrayList<String>()
	private val styles = ArrayList<StyleBlock>()
	private var script: ScriptParser.Script? = null
	private var page: PageOptions? = null
	private val suppress = SuppressReader(text, scanner, diagnostics)
	private val suppressions = ArrayList<Suppression>()
	private val kotlinSuppressed = ArrayList<String>()
	private val annotations = ArrayList<Span>()
	private var nesting = 0
	private var aborted = false

	fun parse(): LitheFile {
		val nodes = content(closesOnBrace = false)
		return LitheFile(
			script?.imports.orEmpty(), script?.props.orEmpty(), script?.chunks.orEmpty(), nodes, styles, page, suppressions + script?.suppressions.orEmpty(),
			kotlinSuppressed + script?.kotlinSuppressed.orEmpty(), annotations + script?.annotations.orEmpty(),
		)
	}

	private fun abort() {
		aborted = true
		pos = text.length
	}

	private fun kotlin(span: Span) = text.kotlinAt(scanner.trim(span))

	/** Content mode, it stops at the end of the file, at an end tag of an open element, or at a `}` when [closesOnBrace]. [fills] is set in component content. */
	private fun content(closesOnBrace: Boolean, fills: MutableList<Fill>? = null): List<Node> {
		val nodes = ArrayList<Node>()
		val value = StringBuilder()
		var valueStart = 0
		fun flush() {
			if (value.isNotEmpty()) nodes += TextNode(value.toString(), Span(valueStart, pos))
			value.clear()
		}
		fun startText() {
			if (value.isEmpty()) valueStart = pos
		}

		/** The `@Suppress` that wait for what follows them. */
		var suppressed = emptyList<SuppressReader.Annotation>()
		fun misplaced() {
			for (annotation in suppressed) error(annotation.span, "`@Suppress` goes before an element, a component, a block or an expression")
			suppressed = emptyList()
		}

		while (!atEnd) {
			val char = peek()
			if (char == '@' && SUPPRESS.matchesAt(text, pos)) {
				flush()
				suppressed += annotation() ?: continue
				continue
			}
			val silenced = suppressed
			if (silenced.isNotEmpty() && !startsWith("<!--") && !char.isWhitespace()) {
				val silenceable = char == '<' && (peek(1).isLetter() || peek(1) == '{') || char == '{' || char == '@' && isIdentifierStart(peek(1))
				if (!silenceable) misplaced()
			}
			when {
				startsWith("<!--") -> {
					flush()
					nodes += comment()
					continue
				}
				char == '<' && peek(1) == '/' && (peek(2).isLetter() || peek(2) == '>') -> {
					val name = END_TAG.matchAt(text, pos)!!.groupValues[1]
					flush()
					if (name in openTags) return nodes
					error(Span(pos, pos + name.length + 2), if (name in VOID_ELEMENTS) "`<$name>` is a void element, it has no end tag" else "stray `</$name>`")
					pos = text.indexOf('>', pos).let { if (it < 0) text.length else it + 1 }
				}
				char == '<' && peek(1).isLetter() -> {
					flush()
					tag()?.let { nodes += it }
				}
				char == '<' && peek(1) == '{' -> {
					flush()
					dynamicTag()?.let { nodes += it }
				}
				char == '{' -> {
					flush()
					if (fills != null && scanner.lambdaParams(Span(pos + 1, text.length)) != null) fills += fill("children", pos)
					else expression()?.let { nodes += it }
				}
				char == '}' && closesOnBrace -> {
					flush()
					return nodes
				}
				char == '@' && isIdentifierStart(peek(1)) && (pos == 0 || !isIdentifierPart(text[pos - 1])) -> {
					flush()
					block(fills)?.let { nodes += it }
				}
				char == '&' -> {
					startText()
					value.append(reference())
				}
				else -> {
					startText()
					value.append(char)
					pos++
				}
			}
			if (silenced.isNotEmpty() && suppressed === silenced && !char.isWhitespace()) {
				for (annotation in silenced) suppressions += Suppression(annotation.rules, Span(annotation.span.start, pos))
				suppressed = emptyList()
			}
		}
		misplaced()
		flush()
		return nodes
	}

	/** Reads the `@Suppress` or `@file:Suppress` at the cursor and what separates it from the next line. Only the former is returned, it waits for a node. */
	private fun annotation(): SuppressReader.Annotation? {
		val annotation = suppress.read(pos) ?: return abort().let { null }
		pos = annotation.span.end
		skipWhitespace()
		annotations += annotation.span
		if (!annotation.file) {
			for (name in annotation.others) if (name == name.uppercase()) error(annotation.span, "`$name` is a warning of Kotlin, silence it in the script or with `@file:Suppress`")
			return annotation
		}
		if (nesting > 0) error(annotation.span, "`@file:Suppress` goes at the top level of the file")
		suppressions += Suppression(annotation.rules, null)
		kotlinSuppressed += annotation.others
		return null
	}

	private fun comment(): Node {
		val start = pos
		val end = text.indexOf("-->", start + 4)
		if (end < 0) error(Span(start, start + 4), "the comment is never closed")
		val contentEnd = if (end < 0) text.length else end
		pos = if (end < 0) text.length else end + 3
		return CommentNode(text.substring(start + 4, contentEnd), Span(start, pos))
	}

	/** The decoded character reference at `&`, or the `&` itself. */
	private fun reference(): String {
		val reference = Entities.referenceAt(text, pos)
		if (reference == null) {
			pos++
			return "&"
		}
		val raw = text.substring(pos, pos + reference.length)
		if (reference.value == null) error(Span(pos, pos + reference.length), "unknown character reference `$raw`")
		pos += reference.length
		return reference.value ?: raw
	}

	private fun expression(): Node? {
		val start = pos
		val end = scanner.closing(pos)
		if (end < 0) return abort().let { null }
		pos = end + 1
		val expr = kotlin(Span(start + 1, end))
		if (expr.code.isEmpty()) error(Span(start, pos), "an expression can't be empty, a literal brace goes in a `@raw { }` block")
		return ExprNode(expr, Span(start, pos))
	}

	private fun tag(): Node? {
		val start = pos
		pos++
		val nameStart = pos
		while (isIdentifierPart(peek()) || peek() == '-') pos++
		val name = text.substring(nameStart, pos)
		if (peek() == ':') error(Span(start, pos + 1), "`$name:` isn't a valid tag name")
		if (name == "head") return headElement(start)
		if (name == "page") return pageElement(start)
		val component = name[0].isUpperCase()
		if (if (component) '-' in name else '_' in name) error(Span(start, pos), "`$name` isn't a valid tag name")
		val head = head()
		if (component) {
			val fills = ArrayList<Fill>()
			val children = if (head.selfClosing) emptyList() else children(name, start, fills)
			return ComponentNode(name, head.attributes, children, fills, Span(start, pos))
		}

		val raw = name in RAW_TEXT_ELEMENTS || head.attributes.any { it is RawAttr }
		val attributes = head.attributes.filterNot { it is RawAttr }
		if (head.selfClosing || name in VOID_ELEMENTS) return ElementNode(name, attributes, emptyList(), raw, Span(start, pos))
		if (!raw) return children(name, start, null).let { ElementNode(name, attributes, it, false, Span(start, pos)) }

		val contentSpan = rawContent(name, start)
		val span = Span(start, pos)
		val css = text.at(contentSpan)
		return when {
			name == "script" && attributes.any { it is StaticAttr && it.name == "kotlin" && it.value == null } -> {
				scriptBlock(attributes, contentSpan, span)
				null
			}
			name == "style" && nesting == 0 && attributes.all { it is StaticAttr && it.name == "global" && it.value == null } -> {
				val global = attributes.isNotEmpty()
				if (styles.any { it.global == global }) error(span, "only one `<style${if (global) " global" else ""}>` block is allowed") else styles += StyleBlock(css, span, global, contentSpan)
				null
			}
			else -> {
				if (name == "script" && escapesTwice(css)) {
					error(contentSpan, "`<!--` followed by `<script` makes the browser read past `</script>`, write `<` as `\\u003c` in the string")
				}
				ElementNode(name, attributes, if (css.isEmpty()) emptyList() else listOf(TextNode(css, contentSpan)), true, span)
			}
		}
	}

	/** `<{expression} ...>content</>`, an element whose name is a value. */
	private fun dynamicTag(): Node? {
		val start = pos
		val end = scanner.closing(start + 1)
		if (end < 0) return abort().let { null }
		val name = kotlin(Span(start + 2, end))
		pos = end + 1
		if (name.code.isEmpty()) error(Span(start, pos), "the name of a `<{...}>` tag can't be empty")
		val head = head()
		if (head.attributes.any { it is RawAttr }) error(Span(start, pos), "`@raw` isn't possible on `<{...}>`")
		val children = if (head.selfClosing) emptyList() else children("", start, null)
		return ElementNode("", head.attributes.filterNot { it is RawAttr }, children, false, Span(start, pos), name)
	}

	/** `<head>` holds elements of the head of the document, wherever its component renders, after `<head`. */
	private fun headElement(start: Int): Node {
		val head = head()
		head.attributes.firstOrNull()?.let { error(it.span, "`<head>` takes no attribute") }
		val children = if (head.selfClosing) emptyList() else children("head", start, null)
		return HeadNode(children, Span(start, pos))
	}

	/** `<page prerender={false} route="..." layout="..." />` at the top level, after `<page`. Kobweb reads the options while it builds, so they are written values. */
	private fun pageElement(start: Int): Node? {
		val head = head()
		if (!head.selfClosing) {
			children("page", start, null)
			error(Span(start, pos), "`<page>` holds nothing, write `<page ... />`")
		}
		val span = Span(start, pos)
		when {
			nesting > 0 -> error(span, "`<page>` goes at the top level of the file")
			page != null -> error(span, "only one `<page>` is allowed")
		}
		var prerender: Boolean? = null
		var route: String? = null
		var layout: String? = null
		for (attribute in head.attributes) {
			val value = (attribute as? StaticAttr)?.value
			val code = (attribute as? ExprAttr)?.expr?.code
			when {
				attribute.name == "prerender" && attribute is StaticAttr && value == null -> prerender = true
				attribute.name == "prerender" && (code == "true" || code == "false") -> prerender = code == "true"
				attribute.name == "route" && value != null -> route = value
				attribute.name == "layout" && value != null -> layout = value
				else -> error(attribute.span, "`<page>` takes `prerender={false}`, `route=\"...\"` and `layout=\"...\"`, as written values")
			}
		}
		if (nesting == 0 && page == null) page = PageOptions(prerender, route, layout, span)
		return null
	}

	private fun scriptBlock(attributes: List<Attribute>, content: Span, span: Span) {
		when {
			nesting > 0 -> error(span, "`<script kotlin>` goes at the top level of the file")
			script != null -> error(span, "only one `<script kotlin>` block is allowed")
			attributes.size > 1 -> error(span, "`<script kotlin>` takes no other attribute")
			else -> script = ScriptParser(text, scanner, diagnostics).parse(content)
		}
	}

	/** The content of an element up to its end tag, which it consumes. */
	private fun children(tag: String, start: Int, fills: MutableList<Fill>?): List<Node> {
		openTags += tag
		nesting++
		val children = content(closesOnBrace = false, fills)
		nesting--
		openTags.removeLast()
		val end = END_TAG.matchAt(text, pos)
		if (end != null && end.groupValues[1] == tag) {
			pos = end.range.last + 1
			skipWhitespace()
			expect('>')
		} else if (!aborted) error(Span(start, start + tag.length + 1), "`<${tag.ifEmpty { "{...}" }}>` is never closed")
		return children
	}

	/** The content of a raw text element, which is never parsed, up to its end tag which is consumed. */
	private fun rawContent(tag: String, tagStart: Int): Span {
		val start = pos
		/** What ends the element in HTML, so the content can be written into the page as it is. */
		val end = Regex("</${Regex.escape(tag)}(?=[\\s/>])", RegexOption.IGNORE_CASE).find(text, start)
		if (end == null) {
			error(Span(tagStart, tagStart + tag.length + 1), "`<$tag>` is never closed")
			pos = text.length
			return Span(start, text.length)
		}
		pos = end.range.last + 1
		skipWhitespace()
		expect('>')
		return Span(start, end.range.first)
	}

	/** The attributes of a start tag, up to and including its `>` or `/>`. */
	private fun head(): Head {
		val attributes = ArrayList<Attribute>()
		while (true) {
			skipWhitespace()
			when {
				atEnd -> {
					error(Span(pos, pos), "the tag is never closed, expected `>`")
					return Head(attributes, true)
				}
				peek() == '>' -> {
					pos++
					return Head(attributes, false)
				}
				startsWith("/>") -> {
					pos += 2
					return Head(attributes, true)
				}
				else -> attribute()?.let { attributes += it }
			}
		}
	}

	private fun attribute(): Attribute? = when (peek()) {
		'{' -> shorthand()
		'@' -> directive()
		else -> plainAttribute()
	}

	/** `{name}`, `{*expr}`, or `{::name}` and `{receiver::name}`, short for `name={...}`. */
	private fun shorthand(): Attribute? {
		val start = pos
		val end = scanner.closing(pos)
		if (end < 0) return abort().let { null }
		pos = end + 1
		val inner = kotlin(Span(start + 1, end))
		val span = Span(start, pos)
		return when {
			inner.code.startsWith('*') -> SpreadAttr(kotlin(Span(inner.span.start + 1, inner.span.end)), span)
			IDENTIFIER.matches(inner.code) -> ExprAttr(inner.code, inner, span)
			REFERENCE.matches(inner.code) -> ExprAttr(inner.code.substringAfter("::").trim(), inner, span)
			else -> error(span, "a braced attribute is a plain name, `::name` or `*expr`, write `name={expr}` for an expression").let { null }
		}
	}

	/** `@raw`, `@ref={}` and `@mount={}`. */
	private fun directive(): Attribute? {
		val start = pos
		pos++
		val nameStart = pos
		while (isIdentifierPart(peek()) || peek() == '-') pos++
		val name = text.substring(nameStart, pos)
		when {
			name.isEmpty() -> return error(Span(start, pos), "expected an attribute name after `@`").let { null }
			name == "raw" -> return RawAttr(Span(start, pos))
			name != "ref" && name != "mount" -> {
				val span = Span(start, pos)
				/** The value is skipped, or its code would be read as attributes. */
				if (peek() == '=') pos++
				skipWhitespace()
				if (peek() == '{') pos = scanner.closing(pos).takeIf { it >= 0 }?.plus(1) ?: return abort().let { null }
				return error(span, "a tag has no `@$name`, write `on$name { ... }` to listen to an event").let { null }
			}
			peek() != '=' -> return error(Span(start, pos), "`${text.substring(start, pos)}` needs a value, write `={...}`").let { null }
		}
		pos++
		skipWhitespace()
		if (peek() != '{') return error(Span(pos, pos), "expected `{`").let { null }
		val open = pos
		val end = scanner.closing(pos)
		if (end < 0) return abort().let { null }
		pos = end + 1
		val inner = Span(open + 1, end)
		val span = Span(start, pos)
		val (params, body) = lambda(inner)
		/** The element is `it` unless the block names it. */
		if (name == "mount") return ThisAttr(params ?: Kotlin("it", body.span), body, span)
		if (params == null) return ThisAttr(null, body, span)
		return error(span, "`@ref` takes the variable that holds the element, write `@mount={ }` to run code with it").let { null }
	}

	/** The parameters and the body of the lambda whose braces hold [inner]. */
	private fun lambda(inner: Span): Pair<Kotlin?, Kotlin> {
		val head = scanner.lambdaParams(inner)
		return head?.let { kotlin(Span(it.start, it.end - 2)) } to kotlin(Span(head?.end ?: inner.start, inner.end))
	}

	/** The `{ }` of the handler [name], whose tag attribute starts at [start]. */
	private fun handler(name: String, start: Int): EventAttr? {
		val open = pos
		val end = scanner.closing(open)
		if (end < 0) return abort().let { null }
		pos = end + 1
		val (params, body) = lambda(Span(open + 1, end))
		val event = EventAttr(name, params, body, Span(start, pos))
		val read = event.uncalled
		if (event.call != null) error(event.span, "`$name { ${body.code} }` does nothing with the function, write `$name={${body.code}}` to call it with the event")
		else if (read != null) {
			val reference = if ('.' in read) "${read.substringBeforeLast('.').trim()}::${read.substringAfterLast('.').trim()}" else "::$read"
			error(event.span, "`$name { $read }` reads `$read` without calling it, write `$name { $read() }`, or `$name={$reference}` for a function that takes the event")
		}
		return event
	}

	private fun plainAttribute(): Attribute? {
		val start = pos
		while (!atEnd && !peek().isWhitespace() && peek() !in "=>/\"'{<") pos++
		if (pos == start) {
			error(Span(pos, pos + 1), "unexpected `${peek()}` in a tag")
			pos++
			return null
		}
		val name = text.substring(start, pos)
		val afterName = pos
		val handles = HANDLER_NAME.matches(name)
		if (handles) {
			/** On the same line only, like a trailing lambda: on the next one, `{name}` is an attribute of its own. */
			while (peek() == ' ' || peek() == '\t') pos++
			if (peek() == '{') return handler(name, start)
		}
		skipWhitespace()
		if (peek() != '=') {
			pos = afterName
			return StaticAttr(name, null, Span(start, pos))
		}
		pos++
		skipWhitespace()
		if (peek() == '{') {
			val end = scanner.closing(pos)
			if (end < 0) return abort().let { null }
			val inner = Span(pos + 1, end)
			if (handles && scanner.lambdaParams(inner) != null) return handler(name, start)
			val items = scanner.listItems(inner).map { kotlin(it) }
			pos = end + 1
			return if (items.size > 1) ListAttr(name, items, Span(start, pos)) else ExprAttr(name, items.singleOrNull() ?: kotlin(inner), Span(start, pos))
		}
		val quote = peek().takeIf { it == '"' || it == '\'' }
		val quoteStart = pos
		if (quote != null) pos++
		val parts = valueParts { if (quote != null) it == quote else it.isWhitespace() || it == '>' }
		if (quote != null) {
			if (peek() == quote) pos++ else if (!aborted) error(Span(quoteStart, quoteStart + 1), "the attribute value is never closed")
		}
		val span = Span(start, pos)
		return when {
			parts.isEmpty() -> StaticAttr(name, "", span)
			parts.all { it is ValuePart.Literal } -> StaticAttr(name, parts.joinToString("") { (it as ValuePart.Literal).text }, span)
			else -> InterpolatedAttr(name, parts, span)
		}
	}

	/** The parts of an attribute value up to the first character where [isEnd] holds: `{expr}` and literal text. */
	private fun valueParts(isEnd: (Char) -> Boolean): List<ValuePart> {
		val parts = ArrayList<ValuePart>()
		val literal = StringBuilder()
		fun flush() {
			if (literal.isNotEmpty()) parts += ValuePart.Literal(literal.toString())
			literal.clear()
		}
		while (!atEnd && !isEnd(peek())) {
			val char = peek()
			when {
				char == '{' -> {
					val end = scanner.closing(pos)
					if (end < 0) {
						abort()
						break
					}
					flush()
					parts += ValuePart.Expr(kotlin(Span(pos + 1, end)))
					pos = end + 1
				}
				char == '&' -> literal.append(reference())
				else -> {
					literal.append(char)
					pos++
				}
			}
		}
		flush()
		return parts
	}

	/** The block or render that starts at `@`, null when it produced nothing or an error. */
	private fun block(fills: MutableList<Fill>?): Node? {
		val start = pos
		pos++
		val name = text.substring(pos, scanner.identifierEnd(pos))
		pos += name.length
		return when {
			name == "if" -> ifBlock(start)
			name == "for" -> forBlock(start)
			name == "key" -> keyBlock(start)
			name == "when" -> whenBlock(start)
			name == "val" -> valDeclaration(start)
			name == "fun" -> funBlock(start)
			name == "await" -> awaitBlock(start)
			name == "try" -> tryBlock(start)
			name == "html" && peek() == '(' -> HtmlNode(kotlin(parens()), Span(start, pos))
			name == "else" || name == "pending" || name == "catch" -> {
				val opener = when (name) {
					"else" -> "`@if` before it, and a `@for` only takes `@else { }`"
					"catch" -> "`@await` or `@try` before it"
					else -> "`@await` before it"
				}
				error(Span(start, pos), "`@$name` has no $opener")
				null
			}
			name == "raw" && opensBlock() -> rawBlock(start)
			peek() == '(' -> RenderNode(name, kotlin(parens()), Span(start, pos))
			peek().isWhitespace() && opensBlock() -> {
				val fill = fill(name, start)
				if (fills != null) fills += fill
				else error(Span(start, start + name.length + 1), "`@$name { }` fills a children prop of a component, it only works between the tags of a component")
				null
			}
			else -> RenderNode(name, null, Span(start, pos))
		}
	}

	/** Moves to a `{` that follows optional whitespace, or stays when there is none. */
	private fun opensBlock(): Boolean {
		val save = pos
		skipWhitespace()
		if (peek() == '{') return true
		pos = save
		return false
	}

	/** The span inside the parentheses at the cursor. */
	private fun parens(): Span {
		val open = pos
		val end = scanner.closing(open)
		if (end < 0) return abort().let { Span(open, open) }
		pos = end + 1
		return Span(open + 1, end)
	}

	private fun headParens(keyword: String): Span {
		skipWhitespace()
		if (peek() == '(') return parens()
		error(Span(pos, pos), "expected `(` after `@$keyword`")
		return Span(pos, pos)
	}

	/** `{ ... }` at the cursor, with the `params ->` head of a lambda when [withParams]. */
	private fun braceBody(withParams: Boolean = false): Body {
		skipWhitespace()
		val open = pos
		if (!expect('{')) return Body(null, emptyList(), open)
		val head = if (withParams) scanner.lambdaParams(Span(pos, text.length)) else null
		val params = head?.let {
			pos = it.end
			kotlin(Span(it.start, it.end - 2))
		}
		nesting++
		val children = content(closesOnBrace = true)
		nesting--
		if (peek() == '}') pos++ else if (!aborted) error(Span(open, open + 1), "`{` is never closed")
		return Body(params, children, open)
	}

	private fun fill(name: String, start: Int) = braceBody(withParams = true).let { Fill(name, it.params, it.children, Span(start, pos)) }

	private fun ifBlock(start: Int): Node {
		val branches = ArrayList<Branch>()
		var branchStart = start
		var condition: Kotlin? = kotlin(headParens("if"))
		while (true) {
			branches += braceBody().let { Branch(condition, it.children, Span(branchStart, pos)) }
			if (aborted || condition == null) break
			val save = pos
			branchStart = elseKeyword() ?: break
			if (startsWith("if") && !isIdentifierPart(peek(2))) {
				pos += 2
				condition = kotlin(headParens("if"))
			} else if (peek() == '{') condition = null
			else {
				pos = save
				break
			}
		}
		return IfNode(branches, Span(start, pos))
	}

	/** Moves past an `@else` that follows optional whitespace and gives where it starts, or stays and gives null. */
	private fun elseKeyword(): Int? {
		val save = pos
		skipWhitespace()
		val at = pos
		if (!startsWith("@else") || isIdentifierPart(peek(5))) {
			pos = save
			return null
		}
		pos += 5
		skipWhitespace()
		return at
	}

	private fun keyBlock(start: Int): Node {
		val value = kotlin(headParens("key"))
		return KeyNode(value, braceBody().children, Span(start, pos))
	}

	/** `@when (subject) { condition -> { } }`, the subject is optional and the conditions are the ones of a Kotlin `when`. */
	private fun whenBlock(start: Int): Node {
		skipWhitespace()
		val subject = if (peek() == '(') kotlin(parens()) else null
		skipWhitespace()
		val open = pos
		val branches = ArrayList<WhenBranch>()
		if (!expect('{')) return WhenNode(subject, branches, Span(start, pos))
		while (true) {
			skipWhitespace()
			if (atEnd) {
				if (!aborted) error(Span(open, open + 1), "`{` is never closed")
				break
			}
			if (peek() == '}') {
				pos++
				break
			}
			val branchStart = pos
			val arrow = scanner.arrow(pos)
			if (arrow < 0) {
				error(Span(pos, pos), "a branch of `@when` is written `condition -> { }`")
				abort()
				break
			}
			val condition = kotlin(Span(pos, arrow))
			pos = arrow + 2
			branches += WhenBranch(condition, braceBody().children, Span(branchStart, pos))
		}
		return WhenNode(subject, branches, Span(start, pos))
	}

	/** `@fun name(a: Type, b: Type = default) { }`, which takes the whitespace after it since it renders nothing where it is written. */
	private fun funBlock(start: Int): Node? {
		skipWhitespace()
		val name = text.substring(pos, scanner.identifierEnd(pos))
		pos += name.length
		skipWhitespace()
		if (name.isEmpty() || peek() != '(') {
			error(Span(start, pos), "local markup is written `@fun name(value: Type) { }`")
			return null
		}
		val params = scanner.listItems(parens()).mapNotNull(::parameter)
		val children = braceBody().children
		val end = pos
		skipWhitespace()
		return FunNode(name, params, children, Span(start, end))
	}

	private fun parameter(span: Span): Parameter? {
		val head = PARAMETER.matchAt(text, span.start)?.takeIf { it.range.last < span.end }
		if (head == null) {
			error(span, "a parameter of `@fun` needs a type, write `name: Type`")
			return null
		}
		val parts = scanner.splitTopLevel(Span(head.range.last + 1, span.end), '=')
		return Parameter(head.groupValues[1], kotlin(parts[0]), parts.getOrNull(1)?.let { kotlin(Span(it.start, span.end)) })
	}

	/** `@val name: Type = value`, which takes the rest of its line and the whitespace after it, so it leaves no text behind. */
	private fun valDeclaration(start: Int): Node? {
		val line = Span(pos, scanner.lineEnd(pos))
		pos = line.end
		skipWhitespace()
		val parts = scanner.splitTopLevel(line, '=')
		val head = VAL_HEAD.matchEntire(text.substring(parts[0].start, parts[0].end))
		if (head == null || parts.size < 2 || parts[1].start >= line.end) {
			error(Span(start, line.end), "a local value is written `@val name = value`, or `@val name: Type = value`")
			return null
		}
		if (CONTINUATION.matchAt(text, pos) != null) error(Span(pos, pos + 1), "the value of `@val` continues on the next line, wrap it in parentheses")
		val type = head.groups[2]?.let { kotlin(Span(parts[0].start + it.range.first, parts[0].start + it.range.last + 1)) }
		return ValNode(head.groupValues[1], type, kotlin(Span(parts[1].start, line.end)), Span(start, line.end))
	}

	private fun forBlock(start: Int): Node {
		val header = headParens("for")
		val parts = scanner.listItems(header)
		var key: Kotlin? = null
		for (part in parts.drop(1)) {
			val match = KEY.matchAt(text, part.start)
			if (match != null && match.range.last < part.end) key = kotlin(Span(match.range.last + 1, part.end))
			else error(part, "only `key = ...` can follow the loop header")
		}
		val children = braceBody().children
		val end = pos
		val empty = if (elseKeyword() != null && peek() == '{') braceBody().children else emptyList<Node>().also { pos = end }
		return ForNode(kotlin(parts.firstOrNull() ?: header), key, children, empty, Span(start, pos))
	}

	private fun awaitBlock(start: Int): Node {
		val header = kotlin(headParens("await"))
		val children = braceBody().children
		var pending: List<Node>? = null
		var catch: Catch? = null
		while (!aborted) {
			val save = pos
			skipWhitespace()
			val name = listOf("pending", "catch").firstOrNull { startsWith("@$it") && !isIdentifierPart(peek(it.length + 1)) }
			if (name == null) {
				pos = save
				break
			}
			val at = pos
			pos += name.length + 1
			if (name == "pending") {
				if (pending != null) error(Span(at, pos), "duplicate `@pending`")
				pending = braceBody().children
			} else {
				if (catch != null) error(Span(at, pos), "duplicate `@catch`")
				val parameter = kotlin(headParens("catch"))
				if (!aborted && !IDENTIFIER.matches(parameter.code)) error(parameter.span, "`@catch` takes the name of the error, write `@catch (e) { }`")
				catch = Catch(parameter.code, braceBody().children, Span(at, pos))
			}
		}
		return AwaitNode(header, children, pending, catch, Span(start, pos))
	}

	/**
	 * `@try { } @catch { error, retry -> }`: the head of the `@catch` names the error and the function that tries again. Without a `@catch`, nothing
	 * shows in place of the content when it throws.
	 */
	private fun tryBlock(start: Int): Node? {
		val children = braceBody().children
		if (aborted) return null
		val save = pos
		skipWhitespace()
		if (!(startsWith("@catch") && !isIdentifierPart(peek(6)))) {
			pos = save
			return TryNode(children, null, Span(start, pos))
		}
		val at = pos
		pos += "@catch".length
		val body = braceBody(withParams = true)
		val names = body.params?.code?.split(',')?.map { it.trim() }.orEmpty()
		val valid = names.size <= 2 && names.all { IDENTIFIER.matches(it) }
		if (body.params != null && !valid) error(body.params.span, "`@catch` of a `@try` names the error and the function that tries again, write `@catch { error, retry -> }`")
		return TryNode(children, TryCatch(names.getOrNull(0).takeIf { valid }, names.getOrNull(1).takeIf { valid }, body.children, Span(at, pos)), Span(start, pos))
	}

	/** `@raw { }` counts braces and nothing else, so the content may hold strings with unbalanced braces only when they are escaped by the author. */
	private fun rawBlock(start: Int): Node {
		val open = pos
		pos++
		var depth = 1
		while (!atEnd && depth > 0) {
			when (peek()) {
				'{' -> depth++
				'}' -> depth--
			}
			pos++
		}
		if (depth > 0) error(Span(open, open + 1), "`{` is never closed")
		return TextNode(text.substring(open + 1, if (depth > 0) pos else pos - 1), Span(start, pos))
	}

	private companion object {
		/** The name is empty for the `</>` of a `<{...}>` element. */
		val END_TAG = Regex("</((?:[A-Za-z][A-Za-z0-9_.:-]*)?)")
		val REFERENCE = Regex("(?:[A-Za-z_]\\w*\\s*)?::\\s*[A-Za-z_]\\w*")
		val PARAMETER = Regex("([A-Za-z_]\\w*)\\s*:")
		val KEY = Regex("key\\s*=(?!=)")
		val VAL_HEAD = Regex("([A-Za-z_]\\w*)\\s*(?::\\s*([\\s\\S]+?))?")
		/** What can only go on from the line before, markup never starts like this. */
		val CONTINUATION = Regex("\\.[A-Za-z_]|\\?[.:]|&&|\\|\\|")
	}
}
