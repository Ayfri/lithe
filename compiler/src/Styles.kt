package io.github.ayfri.lithe.compiler

/** A piece of the stylesheet: CSS text, or a constant the Kotlin compiler inlines. */
internal sealed interface CssSegment {
	data class Literal(val text: String) : CssSegment
	data class Constant(val value: CssPiece.Value) : CssSegment
}

/** A piece of the value of a custom property: text glued to a value, or the value. */
internal sealed interface VariablePart {
	data class Literal(val text: String) : VariablePart
	data class Value(val value: CssPiece.Value) : VariablePart
}

/**
 * The custom property [name] that carries a runtime value of a style block, set on the root elements of the component that hold one of the [subjects], the
 * elements the rules reading it style. Null subjects mean every root, when those rules can reach other elements.
 */
internal data class CssVariable(val name: String, val parts: List<VariablePart>, val subjects: List<SelectorTarget>?)

/** What an element must have for a scoped selector to match it, an empty target matches every element. */
internal data class SelectorTarget(val tag: String?, val classes: List<String>, val ids: List<String>) {
	/** True unless the element can't ever match: dynamic and spread attributes can hold any class and id, and a `<{...}>` element can take any tag. */
	fun matches(element: ElementNode) = (tag == null || element.dynamic != null || tag.equals(element.tag, ignoreCase = true)) &&
		element.mayHold("class", classes) && element.mayHold("id", ids)

	private fun ElementNode.mayHold(attribute: String, tokens: List<String>): Boolean {
		if (tokens.isEmpty() || attributes.any { it is SpreadAttr }) return true
		return when (val value = attributes.firstOrNull { it.name == attribute }) {
			null -> false
			is StaticAttr -> value.value.orEmpty().split(CLASS_SEPARATORS).containsAll(tokens)
			else -> true
		}
	}
}

/** What separates the names of a class list in HTML, which can span several lines. */
private val CLASS_SEPARATORS = Regex("[ \t\r\n\u000C]+")

/** A scoped selector of a rule, written at [span]: one element has to match each of its [targets] for it to apply. */
internal data class ScopedSelector(val span: Span, val targets: List<SelectorTarget>)

internal class Stylesheet(
	val segments: List<CssSegment>,
	val variables: List<CssVariable>,
	val scope: String,
	val selectors: List<ScopedSelector>,
) {
	private val targets = selectors.flatMap { it.targets }

	/** The CSS before the Kotlin compiler inlines its constants, each written `${NAME}`. */
	val css
		get() = segments.joinToString("") { segment ->
			when (segment) {
				is CssSegment.Literal -> segment.text
				is CssSegment.Constant -> segment.value.items.joinToString(" ") { "\${${it.code}}" }
			}
		}

	/** True when a scoped selector could match the element, which then carries the scope class. */
	fun scopes(element: ElementNode) = targets.any { it.matches(element) }
}

/**
 * Compiles the style blocks of a component into one minified stylesheet. Selectors of a `<style>` block get the scope class of the component on every
 * compound, `:global(...)` and `&` excepted. A runtime value becomes a custom property, a constant one is inlined, and selectors and at-rule preludes
 * only take constants.
 */
internal class StyleCompiler(
	private val text: String,
	private val scanner: KotlinScanner,
	private val diagnostics: Diagnostics,
	private val constants: Set<String>,
	private val scope: String,
) {
	private val segments = ArrayList<CssSegment>()
	private val variables = ArrayList<CssVariable>()
	private val selectors = ArrayList<ScopedSelector>()

	fun compile(blocks: List<StyleBlock>): Stylesheet {
		for (block in blocks.sortedBy { !it.global }) {
			items(
				CssParser(text, scanner, diagnostics, block.content).parse(),
				Context(block.global, nested = false, keyframes = false)
			)
		}
		return Stylesheet(segments, variables, scope, selectors)
	}

	/**
	 * [subjects] are the elements the declarations style, null when that isn't known. [descriptors] is the at-rule whose declarations are descriptors.
	 * [grouped] tells that the rules here select as the top level does, inside an at-rule like `@media`.
	 */
	private data class Context(
		val global: Boolean,
		val nested: Boolean,
		val keyframes: Boolean,
		val subjects: List<SelectorTarget>? = null,
		val descriptors: String? = null,
		val grouped: Boolean = false,
	)

	private fun items(items: List<CssItem>, context: Context) {
		for ((index, item) in items.withIndex()) {
			when (item) {
				is CssItem.Rule -> rule(item, context)
				is CssItem.Statement -> {
					statement(item, context)
					if (index < items.lastIndex || !context.nested) literal(";")
				}
			}
		}
	}

	private fun rule(rule: CssItem.Rule, context: Context) {
		val prelude = Template(rule.prelude)
		val head = prelude.text.trim()
		if (head.startsWith('@')) {
			val name = head.substring(1).takeWhile { it.isLetter() || it == '-' }.lowercase()
			constantsOnly(prelude, collapse(head))
			literal("{")
			items(
				rule.items,
				context.copy(
					nested = true, keyframes = name.endsWith("keyframes"), subjects = null, descriptors = name.takeIf { it in DESCRIPTOR_RULES },
					grouped = (!context.nested || context.grouped) && name in GROUPING_RULES,
				),
			)
		} else {
			if (head.isEmpty()) diagnostics.error(rule.span, "a rule of the style block has no selector")
			val list = collapse(head).replace(COMBINATOR_SPACES, "$1")
			constantsOnly(prelude, if (context.keyframes) list else scopeList(list, selectorSpans(text, scanner, rule), context.global))
			literal("{")
			/** A nested rule can select anything around its parent, so only a top level or grouped one tells what it styles. */
			val selecting = !context.global && (!context.nested || context.grouped)
			items(rule.items, context.copy(nested = true, subjects = if (selecting) subjects(list) else null, grouped = false))
		}
		literal("}")
	}

	private fun statement(statement: CssItem.Statement, context: Context) {
		val template = Template(statement.pieces)
		val code = template.text.trim()
		val colon = code.indexOf(':')
		when {
			code.startsWith('@') -> constantsOnly(template, collapse(code))
			!context.nested || colon < 0 -> diagnostics.error(
				statement.span,
				"expected a rule, a declaration must sit inside a rule and read `property: value`"
			)

			else -> {
				constantsOnly(template, code.take(colon).trim() + ":")
				value(template, collapse(code.substring(colon + 1).trim()).replace(COMMA_SPACES, ","), context)
			}
		}
	}

	private fun collapse(css: String) = css.replace(WHITESPACE, " ")

	private fun literal(css: String) {
		val last = segments.lastOrNull()
		if (last is CssSegment.Literal) segments[segments.lastIndex] =
			CssSegment.Literal(last.text + css) else segments += CssSegment.Literal(css)
	}

	/** Writes [css], where every value must be a constant. */
	private fun constantsOnly(template: Template, css: String) = template.expand(css, ::literal) { value ->
		if (isConstant(value)) segments += CssSegment.Constant(value)
		else diagnostics.error(
			value.span,
			"only a `const val` can go in a selector, an at-rule or a property name because custom properties don't work there"
		)
	}

	/** Writes a declaration value, each token with a runtime value becomes a `var()` of a custom property holding the whole token. */
	private fun value(template: Template, css: String, context: Context) {
		var written = 0
		var index = 0
		/** `!important` belongs to the declaration, a custom property that holds it doesn't pass it on. */
		val length = IMPORTANT.find(css)?.range?.first ?: css.length
		while (index < length) {
			if (css[index] in TOKEN_DELIMITERS) {
				index++
				continue
			}
			var start = index
			while (index < length && css[index] !in TOKEN_DELIMITERS) index++
			var end = index
			val runtime = (start until end).mapNotNull { template.value(css[it]) }.filterNot(::isConstant)
			if (runtime.isEmpty()) continue
			val quoted = runtime.firstOrNull { it.quoted }
			if (quoted != null) diagnostics.error(
				quoted.span,
				"only a `const val` can go in a CSS string because `var()` isn't read there"
			)
			else if (context.global) diagnostics.error(
				runtime.first().span,
				"only a `const val` can go in `<style global>` because it styles the whole page"
			)
			else if (context.descriptors != null) diagnostics.error(
				runtime.first().span,
				"only a `const val` can go in `@${context.descriptors}` because its descriptors don't read custom properties"
			)
			/** `url()` doesn't read `var()`, so the custom property holds the whole function, blanks around the value included. */
			val before = css.substring(0, start).trimEnd()
			val close = (end until css.length).firstOrNull { !css[it].isWhitespace() }
			if (before.endsWith("url(", ignoreCase = true) && close != null && css[close] == ')') {
				start = before.length - "url(".length
				end = close + 1
				index = end
			}
			constantsAndText(template, css.substring(written, start))
			literal("var(${variable(template, css.substring(start, end), context.subjects)})")
			written = end
		}
		constantsAndText(template, css.substring(written))
	}

	private fun constantsAndText(template: Template, css: String) =
		template.expand(css, ::literal) { segments += CssSegment.Constant(it) }

	private fun variable(template: Template, token: String, subjects: List<SelectorTarget>?): String {
		val parts = ArrayList<VariablePart>()
		fun text(value: String) {
			val last = parts.lastOrNull()
			if (last is VariablePart.Literal) parts[parts.lastIndex] =
				VariablePart.Literal(last.text + value) else parts += VariablePart.Literal(value)
		}
		template.expand(token, ::text) { parts += VariablePart.Value(it) }
		val same = variables.indexOfFirst { variable -> variable.parts.map(::key) == parts.map(::key) }
		if (same < 0) return "--$scope-${variables.size}".also { variables += CssVariable(it, parts, subjects) }
		val shared = variables[same]
		variables[same] = shared.copy(subjects = shared.subjects?.let { before -> subjects?.let { before + it } })
		return shared.name
	}

	/** What each selector of a scoped list styles, null when one reaches elements the component doesn't write, through `:global` or `&`. */
	private fun subjects(list: String): List<SelectorTarget>? = splitTopLevel(list, ",").map { complex ->
		if (":global(" in complex || '&' in complex) return null
		val compound = splitTopLevel(complex.trim(), " >+~").last()
		target(compound.take(PSEUDO.find(compound)?.range?.first ?: compound.length))
	}

	private fun key(part: VariablePart) = when (part) {
		is VariablePart.Literal -> part.text
		is VariablePart.Value -> part.value.items.joinToString(",", "\${", "}") { it.code }
	}

	/** Constant when every name it reads is a `const val`, qualifiers like `Theme` in `Theme.GAP` aside. */
	private fun isConstant(value: CssPiece.Value) = value.items.all { item ->
		NAMES.findAll(item.code).all {
			it.value in constants || item.code.startsWith(".", it.range.last + 1) && it.value.first().isUpperCase()
		}
	}

	/** [spans] tell where each selector of the list is written, in the order of the list. A [global] list is only rid of its `:global(...)`. */
	private fun scopeList(list: String, spans: List<Span>, global: Boolean) = splitTopLevel(list, ",").withIndex().flatMap { (index, written) ->
		writtenOut(written.trim()).map { complex ->
			val targets = ArrayList<SelectorTarget>()
			val scoped = splitTopLevel(complex, " >+~", keep = true).joinToString("") {
				when {
					it.length == 1 && it[0] in " >+~" -> it
					global -> unglobal(it, spans[index])
					else -> scopeCompound(it, targets, spans[index])
				}
			}
			if (targets.isNotEmpty()) selectors += ScopedSelector(spans[index], targets)
			scoped
		}
	}.joinToString(",")

	/**
	 * [complex] as one selector per entry of each `:global` list outside parentheses, so each keeps its own specificity. Inside `:not()` and the like, the
	 * list stays one selector, see [unglobal].
	 */
	private fun writtenOut(complex: String): List<String> {
		/** Where the colon before each part is, none of which sits inside parentheses. */
		var colon = -1
		for (part in splitTopLevel(complex, ":")) {
			if (colon >= 0 && part.startsWith("global(")) {
				val end = globalEnd(complex, colon) ?: break
				val entries = splitTopLevel(complex.substring(colon + GLOBAL.length, end), ",")
				if (entries.size > 1) return entries.flatMap { writtenOut(complex.replaceRange(colon + GLOBAL.length, end, it.trim())) }
			}
			colon += part.length + 1
		}
		return listOf(complex)
	}

	/** The `:global(...)` that open a compound take no scope class, nor does a compound that only adds pseudo-classes to them. */
	private fun scopeCompound(compound: String, targets: MutableList<SelectorTarget>, span: Span): String {
		/** A view transition hangs off the root element of the page, which no component writes, so a scope class would match nothing. */
		if (compound.isEmpty() || compound.startsWith('&') || compound.startsWith("::view-transition")) return unglobal(compound, span)
		var from = 0
		while (compound.startsWith(GLOBAL, from)) from = (globalEnd(compound, from) ?: break) + 1
		/** A later `:global(...)` is one of the colons too, so the scope class goes before it. */
		val pseudo = PSEUDO.find(compound, from)?.range?.first ?: compound.length
		if (from > 0 && from == pseudo) return unglobal(compound, span)
		/** `:root` is the element of the page, which no component writes, so a scoped selector with it never applies. */
		targets += if (ROOT.matchesAt(compound, pseudo)) SelectorTarget("html", emptyList(), emptyList()) else target(compound.substring(from, pseudo))
		return unglobal("${compound.take(pseudo)}.$scope${compound.substring(pseudo)}", span)
	}

	/** [compound] with what each `:global(...)` holds in its place. A list left here sits inside parentheses, where `:is()` keeps it one selector. */
	private fun unglobal(compound: String, span: Span): String {
		var css = compound
		while (true) {
			val start = css.indexOf(GLOBAL)
			if (start < 0) return css
			val end = globalEnd(css, start) ?: return css
			var inside = css.substring(start + GLOBAL.length, end).trim()
			if (splitTopLevel(inside, ",").size > 1) inside = ":is($inside)"
			/** Glued to a name, an element name would only make that name longer. */
			else if (start > 0 && css[start - 1] !in "( ,>+~" && (inside.startsWith('*') || TAG.matchesAt(inside, 0))) diagnostics.error(
				span,
				"`:global($inside)` can't follow another selector without a space because an element name only comes first",
			)
			css = css.replaceRange(start, end + 1, inside)
		}
	}

	/** Where the `:global(` at [start] of [css] closes, escaped parentheses aside, or null when it doesn't. */
	private fun globalEnd(css: String, start: Int): Int? {
		var depth = 0
		var index = start + GLOBAL.length - 1
		while (index < css.length) {
			when (css[index]) {
				'\\' -> index++
				'(' -> depth++
				')' -> if (--depth == 0) return index
			}
			index++
		}
		return null
	}

	private fun target(head: String): SelectorTarget {
		/**
		 * Escapes and constants can spell anything, so such a compound is taken to match every element. Attribute selectors go first: the quoted value of
		 * `[type="email"]` is a placeholder too, and tells nothing about the tag, classes and id.
		 */
		val simple = head.replace(ATTRIBUTE_SELECTOR, "")
		if ('\\' in simple || simple.any { it.code >= PLACEHOLDER.code }) return SelectorTarget(null, emptyList(), emptyList())
		return SelectorTarget(
			TAG.matchAt(simple, 0)?.value,
			CLASS.findAll(simple).map { it.groupValues[1] }.toList(),
			ID.findAll(simple).map { it.groupValues[1] }.toList(),
		)
	}

	/** Splits at the separators outside parentheses and brackets, escaped characters aside. [keep] gives each separator as its own part. */
	private fun splitTopLevel(css: String, separators: String, keep: Boolean = false): List<String> {
		val parts = ArrayList<String>()
		var depth = 0
		var start = 0
		var escapeEnd = 0
		for ((index, char) in css.withIndex()) {
			if (index < escapeEnd) continue
			if (char == '\\') escapeEnd = ESCAPE.matchAt(css, index)?.range?.last?.plus(1) ?: css.length
			else if (char == '(' || char == '[') depth++
			else if (char == ')' || char == ']') depth--
			else if (depth == 0 && char in separators) {
				parts += css.substring(start, index)
				if (keep) parts += char.toString()
				start = index + 1
			}
		}
		parts += css.substring(start)
		return parts
	}

	/** The pieces as one string, each string and value replaced by a placeholder character, so selectors and values are rewritten as plain text. */
	private class Template(private val pieces: List<CssPiece>) {
		val text = pieces.withIndex()
			.joinToString("") { (index, piece) -> if (piece is CssPiece.Text) piece.value else (PLACEHOLDER + index).toString() }

		fun value(char: Char) =
			if (char >= PLACEHOLDER) pieces.getOrNull(char - PLACEHOLDER) as? CssPiece.Value else null

		/** Writes [css], a part of [text] after rewriting, with its placeholders put back. */
		fun expand(css: String, onText: (String) -> Unit, onValue: (CssPiece.Value) -> Unit) {
			var start = 0
			for ((index, char) in css.withIndex()) {
				if (char < PLACEHOLDER) continue
				val piece = pieces.getOrNull(char - PLACEHOLDER) ?: continue
				if (index > start) onText(css.substring(start, index))
				if (piece is CssPiece.Value) onValue(piece) else onText((piece as CssPiece.Quoted).value)
				start = index + 1
			}
			if (start < css.length) onText(css.substring(start))
		}
	}

	private companion object {
		/** The first character of a private use area, no stylesheet holds it. */
		const val PLACEHOLDER = 0xE000.toChar()
		const val TOKEN_DELIMITERS = " ,(){}"
		const val GLOBAL = ":global("

		/** At-rules whose declarations are descriptors, which never read the custom properties of an element. */
		val DESCRIPTOR_RULES = setOf("font-face", "property", "counter-style", "font-palette-values")
		/** The at-rules whose rules select from the whole document, as the rules of the top level do. */
		val GROUPING_RULES = setOf("media", "supports", "container", "layer", "starting-style")
		/** The blank that ends a hexadecimal escape is left out: collapsed with the next one, a combinator would be lost. */
		val WHITESPACE = Regex("(?<!\\\\[0-9a-fA-F]{1,6})\\s+")
		/** A hexadecimal escape takes one blank after it, which is then no combinator. */
		val ESCAPE = Regex("\\\\(?:[0-9a-fA-F]{1,6}\\s?|[\\s\\S])")
		/** The spaces around a combinator or a comma, not around an escaped one, which is part of a name. */
		val COMBINATOR_SPACES = Regex("(?:(?<!\\\\) )?(?<!\\\\)([>+~,]) ?")
		val COMMA_SPACES = Regex(" ?, ?")
		val IMPORTANT = Regex("! ?important$", RegexOption.IGNORE_CASE)
		val NAMES = Regex("(?<![\\w.\"'])[A-Za-z_]\\w*|(?<=\\.)[A-Za-z_]\\w*")
		val PSEUDO = Regex("(?<!\\\\):")
		val ROOT = Regex("(?<!\\\\):root(?![\\w-])", RegexOption.IGNORE_CASE)
		val ATTRIBUTE_SELECTOR = Regex("\\[[^\\]]*]")
		val TAG = Regex("[A-Za-z][\\w-]*")
		/** CSS identifiers hold any non-ASCII character, which `\w` doesn't match. */
		val CLASS = Regex("\\.([\\w\\x{80}-\\x{10FFFF}-]+)")
		val ID = Regex("#([\\w\\x{80}-\\x{10FFFF}-]+)")
	}
}

/** The scope class of a component: stable for its path, short, and unlikely to clash. */
internal fun scopeClass(id: String): String {
	var hash = 0x811c9dc5.toInt()
	for (byte in id.encodeToByteArray()) hash = (hash xor byte.toInt()) * 16777619
	return "l-" + hash.toUInt().toString(36)
}
