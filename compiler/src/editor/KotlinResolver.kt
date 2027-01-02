package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.Span

private val MODIFIERS = (
	"abstract actual annotation companion const crossinline data enum expect external final infix inline inner internal lateinit noinline open operator " +
		"out override private protected public reified sealed suspend tailrec value vararg"
	).split(' ').toSet()

private val DECLARING = setOf("val", "var", "fun", "class", "object", "interface", "typealias", "constructor")
private val ASSIGNMENTS = setOf("=", "+=", "-=", "*=", "/=", "%=", "++", "--")
/** What ends a line of a statement that goes on, and what starts the next line of one. */
private val OPEN_END = setOf("=", "+", "-", "*", "/", "%", "&&", "||", "?:", ".", "?.", ",", "->", ":", "+=", "-=")
private val CONTINUES = setOf(".", "?.", "?:", "&&", "||")
/** The symbols a type argument list holds besides the angles and the parentheses of a function type. */
private val TYPE_SYMBOLS = setOf(",", ".", "?", "*", "->", ":", "&")

/**
 * Resolves the names of Kotlin code the way Kotlin scopes them: blocks, lambda and function parameters, loops, `when` and `catch`, classes and their
 * members. It reads no types, so a member `a.b` is never resolved. A declaration of a component is a local of its function, which wins over a member
 * of an implicit receiver, so an unqualified name is exactly what the innermost declaration around it says.
 */
internal class KotlinResolver(private val builder: IndexBuilder, span: Span) {
	private val content = builder.file.content
	private val lexemes = ArrayList<Lexeme>()
	private var at = 0

	init {
		for (lexeme in lex(content, span)) {
			when (lexeme.kind) {
				LexKind.Comment -> builder.token(lexeme.span, TokenType.Comment)
				LexKind.Text -> string(lexeme)
				LexKind.Number -> builder.token(lexeme.span, TokenType.Number)
				LexKind.Keyword -> builder.token(lexeme.span, TokenType.Keyword)
				LexKind.Annotation -> builder.token(lexeme.span, TokenType.Annotation)
				LexKind.Symbol -> builder.token(lexeme.span, TokenType.Operator)
				else -> Unit
			}
			if (lexeme.kind != LexKind.Comment) lexemes += lexeme
		}
	}

	fun run(scope: ScopeNames) {
		while (at < lexemes.size) step(scope)
	}

	/**
	 * Colors a piece of a string. The `$`, `${` and `}` around the code of a template get the color of operators: a piece that goes on after a template
	 * starts with its `}`, and one that leads to a template ends with its `$` or `${`.
	 */
	private fun string(piece: Lexeme) {
		var start = piece.start
		if (piece.text.startsWith('}')) builder.token(Span(start, ++start), TokenType.Operator)
		val marker = if (piece.text.endsWith("\${")) 2 else if (piece.text.endsWith('$')) 1 else 0
		val end = piece.end - marker
		if (marker > 0) builder.token(Span(end, piece.end), TokenType.Operator)
		if (end > start) builder.token(Span(start, end), TokenType.Text)
	}

	/** The `(...)` of a call of [callee], which the code starts with. */
	fun call(scope: ScopeNames, callee: SymbolId?, name: Span) {
		if (current?.isSymbol("(") == true) group(scope, Callee(callee, name))
		run(scope)
	}

	/** Declares the names the code starts with, up to the `->` of a lambda head or its end: `item`, `a, b`, `(a, b)`, `e: Event`. */
	fun parameters(scope: ScopeNames) {
		var typed = false
		while (at < lexemes.size) {
			val token = lexemes[at]
			when {
				token.isSymbol(":") -> typed = true
				token.isSymbol(",") -> typed = false
				token.kind == LexKind.Identifier && !typed && token.text != "_" -> builder.declare(scope, token.span, SymbolKind.Parameter)
				token.kind == LexKind.Identifier && typed -> {
					name(scope)
					continue
				}
			}
			at++
		}
	}

	/** Makes every declaration at the top level of the code usable anywhere in [scope], like the members of a class. */
	fun hoist(scope: ScopeNames, from: Int = scope.span.start) {
		var depth = 0
		var index = at
		while (index < lexemes.size) {
			val token = lexemes[index]
			when {
				token.kind == LexKind.Symbol && token.text in setOf("{", "(", "[") -> depth++
				token.kind == LexKind.Symbol && token.text in setOf("}", ")", "]") -> if (--depth < 0) return
				depth == 0 && token.kind == LexKind.Keyword -> {
					for (name in destructured(index)) builder.hoist(scope, name.span, if (token.text == "var") SymbolKind.Variable else SymbolKind.Value, from)
					declaredAt(index)?.let { (name, kind) -> builder.hoist(scope, name.span, kind, from) }
				}
			}
			index++
		}
	}

	/** The names of the `val (a, b)` whose keyword is at [index]. */
	private fun destructured(index: Int): List<Lexeme> {
		if (lexemes[index].text != "val" && lexemes[index].text != "var" || lexemes.getOrNull(significant(index + 1))?.isSymbol("(") != true) return emptyList()
		val open = significant(index + 1)
		return (open + 1 until lexemes.size).takeWhile { !lexemes[it].isSymbol(")") && !lexemes[it].isSymbol("}") }
			.filter { lexemes[it].kind == LexKind.Identifier && previous(it)?.let { before -> before.isSymbol("(") || before.isSymbol(",") } == true }
			.map(lexemes::get)
	}

	/** The name a declaration keyword at [index] declares, and its kind. */
	private fun declaredAt(index: Int): Pair<Lexeme, SymbolKind>? {
		val keyword = lexemes[index].text
		val kind = when (keyword) {
			"val" -> SymbolKind.Value
			"var" -> SymbolKind.Variable
			"fun" -> SymbolKind.Function
			"class" -> SymbolKind.Class
			"interface" -> SymbolKind.Interface
			"object" -> SymbolKind.Object
			"typealias" -> SymbolKind.TypeAlias
			else -> return null
		}
		if (keyword == "class" && previous(index)?.isSymbol("::") == true) return null
		var next = significant(index + 1)
		next = skipAngles(next)
		/** The name follows the receiver of an extension: `fun List<Int>.total()`. */
		var found: Lexeme? = null
		while (true) {
			val token = lexemes.getOrNull(next)?.takeIf { it.kind == LexKind.Identifier } ?: break
			found = token
			var after = skipAngles(next + 1)
			if (lexemes.getOrNull(after)?.isSymbol("?") == true) after++
			if (lexemes.getOrNull(after)?.text !in setOf(".", "?.")) break
			next = after + 1
		}
		return found?.let { it to kind }
	}

	private val current get() = lexemes.getOrNull(at)

	private fun significant(from: Int): Int {
		var index = from
		while (lexemes.getOrNull(index)?.kind == LexKind.Newline) index++
		return index
	}

	private fun previousIndex(before: Int): Int {
		var index = before - 1
		while (lexemes.getOrNull(index)?.kind == LexKind.Newline) index--
		return index
	}

	private fun previous(before: Int) = lexemes.getOrNull(previousIndex(before))

	private fun skipNewlines() {
		at = significant(at)
	}

	/** The index after the type arguments or parameters that start at [from], or [from] without any. */
	private fun skipAngles(from: Int): Int {
		if (lexemes.getOrNull(from)?.isSymbol("<") != true) return from
		var depth = 0
		var index = from
		while (index < lexemes.size) {
			if (lexemes[index].isSymbol("<")) depth++
			else if (lexemes[index].isSymbol(">") && --depth == 0) return index + 1
			index++
		}
		return index
	}

	/**
	 * The index after the type arguments of a call that start at [from], or [from] when there are none: `apiData<Map<String, String>>("quote")` and
	 * `remember<T> { }` have them, `a < b` and `a < b && c > (d)` don't. Only what a type is made of may sit between the angles, and a `(` or `{` follows.
	 */
	private fun skipTypeArguments(from: Int): Int {
		if (lexemes.getOrNull(from)?.isSymbol("<") != true) return from
		var angles = 0
		var parens = 0
		for (index in from until lexemes.size) {
			val token = lexemes[index]
			when {
				token.isSymbol("<") -> angles++
				token.isSymbol(">") -> if (--angles == 0) return if (lexemes.getOrNull(index + 1)?.let { it.isSymbol("(") || it.isSymbol("{") } == true) index + 1 else from
				token.isSymbol("(") -> parens++
				token.isSymbol(")") -> if (--parens < 0) return from
				token.kind == LexKind.Identifier || token.kind == LexKind.Newline || token.kind == LexKind.Annotation || token.text == "in" -> Unit
				token.kind == LexKind.Symbol && token.text in TYPE_SYMBOLS -> Unit
				else -> return from
			}
		}
		return from
	}

	private fun endOfPrevious() = previous(at)?.end ?: content.length

	private fun step(scope: ScopeNames) {
		val token = lexemes[at]
		when (token.kind) {
			LexKind.Symbol -> when (token.text) {
				"{" -> braces(scope, lambda = true)
				"(", "[" -> group(scope, null)
				else -> at++
			}
			LexKind.Keyword -> when (token.text) {
				"val", "var" -> declaration(scope)
				"fun" -> if (lexemes.getOrNull(at + 1)?.text == "interface") at++ else function(scope)
				"class", "interface", "object" -> if (previous(at)?.isSymbol("::") == true) at++ else classLike(scope)
				"for" -> loop(scope)
				"when" -> whenExpression(scope)
				else -> at++
			}
			LexKind.Identifier -> when {
				token.text == "catch" && lexemes.getOrNull(at + 1)?.isSymbol("(") == true -> catchClause(scope)
				token.text == "typealias" && lexemes.getOrNull(significant(at + 1))?.kind == LexKind.Identifier -> {
					builder.token(token.span, TokenType.Keyword)
					at = significant(at + 1)
					builder.declare(scope, lexemes[at].span, SymbolKind.TypeAlias)
					at++
				}
				else -> name(scope)
			}
			LexKind.Annotation -> annotation(scope)
			else -> at++
		}
	}

	/** An annotation names a class. `return@label` names a block. */
	private fun annotation(scope: ScopeNames) {
		val token = lexemes[at]
		val label = lexemes.getOrNull(at - 1)?.let { it.kind == LexKind.Keyword && it.end == token.start } == true
		at++
		if (label) return
		val name = token.text.drop(1).substringBefore('.')
		scope.find(name, token.start)?.let { builder.occurrences += Occurrence(Span(token.start + 1, token.start + 1 + name.length), it) }
	}

	private fun name(scope: ScopeNames) {
		val index = at
		val token = lexemes[at++]
		val text = token.text.trim('`')
		val adjacent = current
		/** The label of a loop or a lambda: `outer@ for`. */
		if (adjacent?.isSymbol("@") == true && adjacent.start == token.end) {
			at++
			return
		}
		val previous = previous(index)
		val typeArguments = skipTypeArguments(at)
		val after = lexemes.getOrNull(typeArguments)
		val called = after?.isSymbol("(") == true
		val block = after?.isSymbol("{") == true
		val member = previous?.isSymbol(".") == true || previous?.isSymbol("?.") == true
		/** `x::name` is a member of `x`, `::name` a reference to a declaration: a receiver is glued to the `::`, unlike the `)` of an `if (x) ::name`. */
		val memberReference = previous?.isSymbol("::") == true && lexemes.getOrNull(previousIndex(previousIndex(index)))?.let {
			it.end == previous.start && (it.kind == LexKind.Identifier || it.isSymbol(")") || it.isSymbol("?") || it.isSymbol(">"))
		} == true
		if (member || memberReference) {
			builder.token(token.span, if (called || block) TokenType.Method else TokenType.Property)
			while (at < typeArguments) step(scope)
			if (called) group(scope, Callee(null, token.span))
			return
		}
		/** `suspend` also stands before a function type and a lambda. */
		if (token.text == "suspend" || text in MODIFIERS && adjacent != null && (adjacent.text in DECLARING || adjacent.text in MODIFIERS)) {
			builder.token(token.span, TokenType.Keyword)
			return
		}
		val next = lexemes.getOrNull(significant(at))
		val symbol = scope.find(text, token.start)
		val write = next?.kind == LexKind.Symbol && next.text in ASSIGNMENTS || previous?.text == "++" || previous?.text == "--"
		if (symbol != null) builder.use(token.span, symbol, write, called || block)
		else builder.token(
			token.span,
			when {
				text.first().isUpperCase() -> TokenType.Type
				/** The parameter a lambda doesn't name. */
				text == "it" -> TokenType.Parameter
				called || block || isInfix(lexemes.getOrNull(index - 1), lexemes.getOrNull(at)) -> TokenType.Function
				else -> TokenType.Variable
			},
		)
		while (at < typeArguments) step(scope)
		if (called) group(scope, Callee(symbol, token.span))
	}

	/** A name between two values is an infix function: `a to b`, `"x" on shown`. */
	private fun isInfix(before: Lexeme?, after: Lexeme?): Boolean {
		fun Lexeme.isValue() = kind == LexKind.Identifier || kind == LexKind.Text || kind == LexKind.Number
		return before != null && after != null && (before.isValue() || before.isSymbol(")") || before.isSymbol("]")) && (after.isValue() || after.isSymbol("("))
	}

	private class Callee(val symbol: SymbolId?, val name: Span)

	/** `(...)` or `[...]`, whose `name = value` entries name a parameter of the [callee]. */
	private fun group(scope: ScopeNames, callee: Callee?) {
		val open = lexemes[at++]
		val closer = if (open.text == "(") ")" else "]"
		val params = callee?.symbol?.let(builder::declaration)?.params
		val arguments = ArrayList<Call.Argument>()
		while (at < lexemes.size) {
			skipNewlines()
			val first = current ?: break
			if (first.isSymbol(closer) || first.isSymbol("}")) break
			val named = argumentName(params)
			while (at < lexemes.size) {
				val token = lexemes[at]
				if (token.isSymbol(",") || token.isSymbol(closer) || token.isSymbol("}")) break
				step(scope)
			}
			arguments += Call.Argument(Span(first.start, maxOf(first.end, endOfPrevious())), named)
			if (current?.isSymbol(",") != true) break
			at++
		}
		val close = current?.takeIf { it.isSymbol(closer) }
		if (close != null) at++
		if (callee != null && closer == ")") {
			val end = close?.start ?: maxOf(open.end, endOfPrevious())
			builder.calls += Call(callee.symbol, callee.name, Span(open.end, end), arguments)
		}
	}

	/** Reads the `name =` of a named argument, or the `name:` of a parameter of a function type, and says whether it was the former. */
	private fun argumentName(params: List<Declaration>?): Boolean {
		val token = current?.takeIf { it.kind == LexKind.Identifier } ?: return false
		val nextIndex = significant(at + 1)
		val next = lexemes.getOrNull(nextIndex) ?: return false
		val named = next.isSymbol("=")
		if (!named && !next.isSymbol(":")) return false
		val param = if (named) params?.firstOrNull { it.text == token.text } else null
		if (param != null) builder.use(token.span, param.id) else builder.token(token.span, TokenType.Parameter)
		at = nextIndex + 1
		return named
	}

	/** `{ ... }`, a lambda that may name its parameters, or a plain block. */
	private fun braces(scope: ScopeNames, lambda: Boolean, member: Boolean = false, enumeration: Boolean = false) {
		val open = lexemes[at++]
		val child = builder.scope(Span(open.start, content.length), scope)
		if (lambda) lambdaHead(child)
		if (member) hoist(child, open.start)
		if (enumeration) enumEntries(child)
		while (at < lexemes.size && current?.isSymbol("}") != true) step(child)
		child.span = Span(open.start, current?.end ?: endOfPrevious())
		if (current != null) at++
	}

	private fun enumEntries(scope: ScopeNames) {
		while (at < lexemes.size) {
			skipNewlines()
			val token = current ?: return
			if (token.kind == LexKind.Annotation) {
				at++
				continue
			}
			if (token.kind != LexKind.Identifier) return
			builder.declare(scope, token.span, SymbolKind.EnumEntry)
			at++
			if (current?.isSymbol("(") == true) group(scope, null)
			if (current?.isSymbol("{") == true) braces(scope, lambda = false, member = true)
			skipNewlines()
			if (current?.isSymbol(",") != true) return
			at++
		}
	}

	private fun lambdaHead(scope: ScopeNames) {
		val names = ArrayList<Int>()
		var index = significant(at)
		while (true) {
			val token = lexemes.getOrNull(index) ?: return
			if (token.isSymbol("(")) {
				index = significant(index + 1)
				while (lexemes.getOrNull(index)?.kind == LexKind.Identifier) {
					names += index
					index = skipType(significant(index + 1))
					if (lexemes.getOrNull(index)?.isSymbol(",") != true) break
					index = significant(index + 1)
				}
				if (lexemes.getOrNull(index)?.isSymbol(")") != true) return
				index = significant(index + 1)
			} else {
				if (token.kind != LexKind.Identifier) return
				names += index
				index = skipType(significant(index + 1))
			}
			val next = lexemes.getOrNull(index) ?: return
			if (next.isSymbol("->")) break
			if (!next.isSymbol(",")) return
			index = significant(index + 1)
		}
		val arrow = index
		for (name in names) {
			if (lexemes[name].text != "_") builder.declare(scope, lexemes[name].span, SymbolKind.Parameter)
			/** The types of the parameters name classes. */
			at = significant(name + 1)
			if (current?.isSymbol(":") == true) {
				val end = skipType(at)
				at++
				while (at < end) step(scope)
			}
		}
		at = arrow + 1
	}

	/** The index after the `: Type` that starts at [from], or [from] without one. */
	private fun skipType(from: Int): Int {
		if (lexemes.getOrNull(from)?.isSymbol(":") != true) return from
		var depth = 0
		var index = from + 1
		while (index < lexemes.size) {
			val token = lexemes[index]
			if (depth == 0 && (token.text == "," || token.text == "->" || token.text == ")" || token.text == "}")) break
			if (token.text == "(" || token.text == "<") depth++ else if (token.text == ")" || token.text == ">") depth--
			index++
		}
		return index
	}

	private fun declaration(scope: ScopeNames) {
		val keyword = lexemes[at++]
		val mutable = keyword.text == "var"
		skipNewlines()
		at = skipAngles(at)
		skipNewlines()
		val names = ArrayList<Lexeme>()
		if (current?.isSymbol("(") == true) {
			at++
			while (at < lexemes.size && current?.isSymbol(")") != true && current?.isSymbol("}") != true) {
				val token = lexemes[at]
				val before = previous(at)
				if (token.kind == LexKind.Identifier && (before?.isSymbol("(") == true || before?.isSymbol(",") == true)) {
					names += token
					at++
				} else if (token.kind == LexKind.Identifier) name(scope)
				else at++
			}
			if (current?.isSymbol(")") == true) at++
		} else while (current?.kind == LexKind.Identifier) {
			var after = skipAngles(at + 1)
			if (lexemes.getOrNull(after)?.isSymbol("?") == true) after++
			if (lexemes.getOrNull(after)?.text !in setOf(".", "?.")) {
				names += lexemes[at++]
				break
			}
			/** The receiver of an extension property. */
			name(scope)
			at = after + 1
		}
		val delegate = lexemes.getOrNull(skipTypeOf(significant(at)))
		val delegated = delegate?.kind == LexKind.Identifier && delegate.text == "by"
		statement(scope, delegate.takeIf { delegated })
		val full = Span(keyword.start, maxOf(keyword.end, endOfPrevious()))
		val kind = if (mutable) SymbolKind.Variable else SymbolKind.Value
		for (name in names) builder.declare(scope, name.span, kind, full, full.end, mutable, delegated)
	}

	/** The index of what follows the type of a declaration, which `by` or `=` come after. */
	private fun skipTypeOf(from: Int): Int {
		if (lexemes.getOrNull(from)?.isSymbol(":") != true) return from
		var depth = 0
		var index = from + 1
		while (index < lexemes.size) {
			val token = lexemes[index]
			if (depth == 0 && (token.text == "=" || token.text == "by" || token.kind == LexKind.Newline || token.text == "}")) break
			if (token.text == "(" || token.text == "<") depth++ else if (token.text == ")" || token.text == ">") depth--
			index++
		}
		return significant(index)
	}

	/** Reads to the end of the statement, [delegate] being its `by`. */
	private fun statement(scope: ScopeNames, delegate: Lexeme? = null) {
		while (at < lexemes.size) {
			val token = lexemes[at]
			when {
				token === delegate -> {
					builder.token(token.span, TokenType.Keyword)
					at++
				}
				token.kind == LexKind.Newline -> {
					if (!continues(at)) return
					at++
				}
				token.kind == LexKind.Symbol && token.text in setOf(";", ")", "]", "}", ",") -> return
				else -> step(scope)
			}
		}
	}

	private fun continues(newline: Int): Boolean {
		val before = previous(newline)
		if (before != null && (before.kind == LexKind.Symbol && before.text in OPEN_END || before.text == "by")) return true
		val index = significant(newline)
		val next = lexemes.getOrNull(index) ?: return false
		return next.kind == LexKind.Symbol && next.text in CONTINUES || next.text == "else" || next.text == "by" ||
			(next.text == "get" || next.text == "set") && lexemes.getOrNull(index + 1)?.isSymbol("(") == true
	}

	private fun function(scope: ScopeNames) {
		val keyword = lexemes[at]
		val named = declaredAt(at)?.first
		at++
		/** Type parameters and the receiver come before the name. */
		while (at < lexemes.size && current?.isSymbol("(") != true && current?.isSymbol("{") != true && current?.isSymbol("=") != true) {
			if (current === named || current?.kind != LexKind.Identifier) at++ else name(scope)
		}
		val body = builder.scope(Span(keyword.start, content.length), scope)
		/** The name is usable in the body, which may call it, and its parameters are known at the calls inside. */
		val declared = named?.let { builder.declare(scope, it.span, SymbolKind.Function, from = keyword.start) }
		val params = if (current?.isSymbol("(") == true) parameterList(body) else emptyList()
		if (declared != null) builder.declarations[declared.id] = declared.with(Span(keyword.start, declared.name.end), params)
		while (at < lexemes.size) {
			val token = lexemes[at]
			if (token.isSymbol("{") || token.isSymbol("=") || token.isSymbol("}") || token.isSymbol(")")) break
			if (token.kind == LexKind.Newline && lexemes.getOrNull(significant(at))?.text !in setOf("{", "=", "where", ":")) break
			step(body)
		}
		if (current?.isSymbol("{") == true) braces(body, lambda = false)
		else if (current?.isSymbol("=") == true) {
			at++
			skipNewlines()
			statement(body)
		}
		val end = maxOf(keyword.end, endOfPrevious())
		body.span = Span(keyword.start, end)
		if (declared != null) builder.declarations[declared.id] = declared.with(Span(keyword.start, end), params)
	}

	private fun Declaration.with(full: Span, params: List<Declaration>) = Declaration(id, text, kind, file, name, full, mutable, reactive, params, target)

	/** The parameters of a function or of a constructor, whose `val` and `var` ones are members. */
	private fun parameterList(scope: ScopeNames): List<Declaration> {
		at++
		val found = ArrayList<Declaration>()
		while (at < lexemes.size) {
			skipNewlines()
			while (current?.kind == LexKind.Annotation || current?.text in MODIFIERS && lexemes.getOrNull(at + 1)?.isSymbol(":") != true) {
				if (current?.kind == LexKind.Identifier) builder.token(lexemes[at].span, TokenType.Keyword)
				at++
				if (current?.isSymbol("(") == true) group(scope, null)
				skipNewlines()
			}
			if (current?.text == "val" || current?.text == "var") at++
			skipNewlines()
			val name = current ?: break
			if (name.isSymbol(")") || name.isSymbol("}")) break
			if (name.kind == LexKind.Identifier && lexemes.getOrNull(significant(at + 1))?.isSymbol(":") == true) {
				found += builder.declare(scope, name.span, SymbolKind.Parameter)
				at = significant(at + 1) + 1
			}
			/** The type and the default value. */
			while (at < lexemes.size && current?.isSymbol(",") != true && current?.isSymbol(")") != true && current?.isSymbol("}") != true) step(scope)
			if (current?.isSymbol(",") != true) break
			at++
		}
		if (current?.isSymbol(")") == true) at++
		return found
	}

	private fun classLike(scope: ScopeNames) {
		val keyword = lexemes[at]
		val enumeration = previous(at)?.text == "enum"
		val named = declaredAt(at)
		at++
		skipNewlines()
		var declared: Declaration? = null
		if (named != null && current === named.first) {
			declared = builder.declare(scope, named.first.span, named.second, from = keyword.start)
			at++
		}
		val members = builder.scope(Span(keyword.start, content.length), scope)
		at = skipAngles(at)
		var params = emptyList<Declaration>()
		/** The parentheses before the `:` of the supertypes hold the constructor, the ones after it call them. */
		var supertypes = false
		while (at < lexemes.size) {
			val token = lexemes[at]
			if (token.isSymbol("{") || token.isSymbol("}") || token.isSymbol(")") || token.isSymbol("=") || token.isSymbol(";")) break
			if (token.kind == LexKind.Newline) {
				if (!continues(at) && lexemes.getOrNull(significant(at))?.text !in setOf("{", ":", "(", "where")) break
				at++
			} else if (token.isSymbol("(") && !supertypes) params = parameterList(members)
			else if (token.text == "constructor" || token.text in MODIFIERS) {
				builder.token(token.span, TokenType.Keyword)
				at++
			} else {
				if (token.isSymbol(":")) supertypes = true
				step(members)
			}
		}
		if (current?.isSymbol("{") == true) braces(members, lambda = false, member = true, enumeration = enumeration)
		val end = maxOf(keyword.end, endOfPrevious())
		members.span = Span(keyword.start, end)
		if (declared != null) builder.declarations[declared.id] = declared.with(Span(keyword.start, end), params)
	}

	private fun loop(scope: ScopeNames) {
		val keyword = lexemes[at++]
		skipNewlines()
		if (current?.isSymbol("(") != true) return
		at++
		val body = builder.scope(Span(keyword.start, content.length), scope)
		var depth = 0
		while (at < lexemes.size && current?.text != "in" && current?.isSymbol("}") != true) {
			val token = lexemes[at]
			val before = previous(at)
			if (token.isSymbol("(")) depth++
			else if (token.isSymbol(")") && depth-- == 0) break
			if (token.kind == LexKind.Identifier && (before?.isSymbol("(") == true || before?.isSymbol(",") == true)) {
				builder.declare(body, token.span, SymbolKind.Value)
				at++
			} else if (token.kind == LexKind.Identifier) name(scope) else at++
		}
		if (current?.text == "in") at++
		while (at < lexemes.size && current?.isSymbol(")") != true && current?.isSymbol("}") != true) step(scope)
		if (current?.isSymbol(")") == true) at++
		skipNewlines()
		if (current?.isSymbol("{") == true) braces(body, lambda = false) else statement(body)
		body.span = Span(keyword.start, maxOf(keyword.end, endOfPrevious()))
	}

	private fun whenExpression(scope: ScopeNames) {
		val keyword = lexemes[at++]
		skipNewlines()
		var branches = scope
		if (current?.isSymbol("(") == true) {
			at++
			skipNewlines()
			if (current?.text == "val") {
				at = significant(at + 1)
				val name = current?.takeIf { it.kind == LexKind.Identifier }
				if (name != null) {
					branches = builder.scope(Span(keyword.start, content.length), scope)
					builder.declare(branches, name.span, SymbolKind.Value, from = name.end)
					at++
				}
			}
			while (at < lexemes.size && current?.isSymbol(")") != true && current?.isSymbol("}") != true) step(scope)
			if (current?.isSymbol(")") == true) at++
		}
		skipNewlines()
		if (current?.isSymbol("{") == true) braces(branches, lambda = false)
		if (branches !== scope) branches.span = Span(keyword.start, maxOf(keyword.end, endOfPrevious()))
	}

	private fun catchClause(scope: ScopeNames) {
		val keyword = lexemes[at]
		builder.token(keyword.span, TokenType.Keyword)
		at += 2
		val body = builder.scope(Span(keyword.start, content.length), scope)
		val name = current?.takeIf { it.kind == LexKind.Identifier }
		if (name != null) {
			builder.declare(body, name.span, SymbolKind.Parameter)
			at++
		}
		while (at < lexemes.size && current?.isSymbol(")") != true && current?.isSymbol("}") != true) step(body)
		if (current?.isSymbol(")") == true) at++
		skipNewlines()
		if (current?.isSymbol("{") == true) braces(body, lambda = false)
		body.span = Span(keyword.start, maxOf(keyword.end, endOfPrevious()))
	}
}

/** What [name] stands for at [offset]: the innermost declaration, the latest one of a scope. */
internal fun ScopeNames.find(name: String, offset: Int): SymbolId? {
	var scope: ScopeNames? = this
	while (scope != null) {
		for (index in scope.names.indices.reversed()) {
			val declared = scope.names[index]
			if (declared.text == name && declared.from <= offset) return declared.symbol
		}
		scope = scope.parent
	}
	return null
}
