package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.Span

/** Collects what the readers of the script, the markup and the styles of [file] find. */
internal class IndexBuilder(val file: EditorFile, val project: Project) {
	val declarations = HashMap<SymbolId, Declaration>()
	val occurrences = ArrayList<Occurrence>()
	val tokens = ArrayList<Token>()
	val scopes = ArrayList<ScopeNames>()
	val calls = ArrayList<Call>()

	/** The declaration of [symbol], in this file or in another one of the project. */
	fun declaration(symbol: SymbolId) = declarations[symbol] ?: project.declaration(symbol)

	fun scope(span: Span, parent: ScopeNames?) = ScopeNames(span, parent).also(scopes::add)

	/** Makes [text] usable in [scope] from [from] on. */
	fun name(scope: ScopeNames, text: String, symbol: SymbolId, from: Int) {
		scope.names += ScopeNames.Name(text, symbol, from)
	}

	/** A declaration of this file that is usable before the place where it is written, which [declare] reads later. */
	fun hoist(scope: ScopeNames, name: Span, kind: SymbolKind, from: Int): SymbolId {
		val text = file.content.substring(name.start, name.end).trim('`')
		val id = SymbolId.Declared(file.key, name.start)
		val _ = declarations.getOrPut(id) { Declaration(id, text, kind, file, name, name) }
		name(scope, text, id, from)
		return id
	}

	fun declare(
		scope: ScopeNames,
		name: Span,
		kind: SymbolKind,
		full: Span = name,
		from: Int = name.start,
		mutable: Boolean = false,
		reactive: Boolean = false,
		params: List<Declaration>? = null,
		target: SymbolId? = null,
	): Declaration {
		val text = file.content.substring(name.start, name.end).trim('`')
		val id = SymbolId.Declared(file.key, name.start)
		val declaration = Declaration(id, text, kind, file, name, full, mutable, reactive, params, target)
		declarations[id] = declaration
		name(scope, text, id, from)
		occurrences += Occurrence(name, id, Form.Declaration)
		tokens += Token(name, tokenType(declaration, called = false), modifiers(declaration) + TokenModifier.Declaration)
		return declaration
	}

	/** A use of [symbol] in Kotlin code, which gets the color of what it stands for. */
	fun use(span: Span, symbol: SymbolId, write: Boolean = false, called: Boolean = false) {
		occurrences += Occurrence(span, symbol, write = write)
		val declaration = declaration(symbol)
		val extra = if (write) setOf(TokenModifier.Modification) else emptySet()
		tokens += Token(span, tokenType(declaration, called), modifiers(declaration) + extra)
	}

	fun token(span: Span, type: TokenType) {
		tokens += Token(span, type)
	}

	private fun tokenType(declaration: Declaration?, called: Boolean): TokenType = when (declaration?.kind) {
		SymbolKind.Component -> TokenType.Component
		SymbolKind.Prop, SymbolKind.EnumEntry -> TokenType.Property
		SymbolKind.Variable, SymbolKind.Value, SymbolKind.StyleClass -> TokenType.Variable
		SymbolKind.Function, SymbolKind.LocalMarkup -> TokenType.Function
		SymbolKind.Class, SymbolKind.Interface, SymbolKind.Object, SymbolKind.TypeAlias -> TokenType.Type
		SymbolKind.Parameter -> TokenType.Parameter
		/** An import of something outside the project: Kotlin names classes in upper case. */
		SymbolKind.Import, null -> declaration?.target?.let(::declaration)?.let { tokenType(it, called) } ?: when {
			declaration?.text?.firstOrNull()?.isUpperCase() == true -> TokenType.Type
			called -> TokenType.Function
			else -> TokenType.Variable
		}
	}

	private fun modifiers(declaration: Declaration?) = buildSet {
		if (declaration == null) return@buildSet
		if (declaration.reactive) add(TokenModifier.Reactive)
		if (!declaration.mutable && (declaration.kind == SymbolKind.Value || declaration.kind == SymbolKind.Prop)) add(TokenModifier.Readonly)
	}

	fun build() = FileIndex(file, project, declarations, occurrences.sortedBy { it.span.start }, tokens, scopes, calls)
}
