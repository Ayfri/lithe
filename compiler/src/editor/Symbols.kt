package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.Span

/** A file the editor knows, [key] telling it apart from every other one: two modules can hold a file of the same path. */
class EditorFile(val key: String, val source: LitheSource) {
	val content get() = source.content
}

enum class SymbolKind {
	Component, Prop, Variable, Value, Function, Class, Interface, Object, TypeAlias, EnumEntry, Parameter, LocalMarkup, Import, StyleClass,
}

/** What a name stands for, the same in every file that uses it. [file] is the key of the file that declares it. */
sealed interface SymbolId {
	val file: String

	data class OfComponent(override val file: String) : SymbolId

	data class OfProp(override val file: String, val name: String) : SymbolId

	/** A declaration of a script, of the markup or of a `.kt` file, at the [offset] of its name. */
	data class Declared(override val file: String, val offset: Int) : SymbolId

	/** A class of the style blocks of a component. */
	data class OfStyleClass(override val file: String, val name: String) : SymbolId
}

/**
 * Where a symbol is declared: [name] is what a rename replaces and [full] the whole declaration. [reactive] is a value the page follows, [params] are the
 * parameters of what is called, and [target] is what an import alias stands for.
 */
class Declaration(
	val id: SymbolId,
	val text: String,
	val kind: SymbolKind,
	val file: EditorFile,
	val name: Span,
	val full: Span,
	val mutable: Boolean = false,
	val reactive: Boolean = false,
	val params: List<Declaration>? = null,
	val target: SymbolId? = null,
)

/**
 * How a name is written, which tells a rename what to write instead: [Shorthand] is the one `{name}` that names both an attribute and its value, and
 * [ChangeCallback] the `onNameChange` of a `prop var name`.
 */
sealed interface Form {
	data object Plain : Form
	data object Declaration : Form

	/** [whole] is the `{...}` of the attribute, [value] the code in it, and [namesAttribute] which of the two this occurrence is. */
	data class Shorthand(val whole: Span, val attribute: String, val value: String, val namesAttribute: Boolean) : Form

	data object ChangeCallback : Form
}

class Occurrence(val span: Span, val symbol: SymbolId, val form: Form = Form.Plain, val write: Boolean = false)

/** The names a part of a file declares: [span] is where they can be used, each [Name] from its offset on. */
class ScopeNames(var span: Span, val parent: ScopeNames?) {
	class Name(val text: String, val symbol: SymbolId, val from: Int)

	val names = ArrayList<Name>()
}

/** A call of the code or of `@name(...)`: [callee] is what it calls when the file knows it, [parens] what is between the parentheses. */
class Call(val callee: SymbolId?, val name: Span, val parens: Span, val arguments: List<Argument>) {
	/** [named] is true for `name = value`. */
	class Argument(val span: Span, val named: Boolean)
}

/** Everything the names of [file] stand for. [occurrences] are in order. */
class FileIndex(
	val file: EditorFile,
	val project: Project,
	val declarations: Map<SymbolId, Declaration>,
	val occurrences: List<Occurrence>,
	val tokens: List<Token>,
	val scopes: List<ScopeNames>,
	val calls: List<Call>,
) {
	/** The names at [offset], the end of a name included. The value of a shorthand comes before the attribute it also names. */
	fun at(offset: Int): List<Occurrence> = occurrences.filter { offset >= it.span.start && offset <= it.span.end }
		.sortedBy { (it.form as? Form.Shorthand)?.namesAttribute == true }

	/** The names that can be used at [offset], the innermost ones first and shadowed ones left out. */
	fun visibleAt(offset: Int): List<ScopeNames.Name> {
		fun ScopeNames.chain() = generateSequence(this) { it.parent }
		/** The smallest scope there, and among the ones that cover the same text the one nested in the others. */
		val innermost = scopes.filter { offset >= it.span.start && offset <= it.span.end }
			.minWithOrNull(compareBy<ScopeNames> { it.span.end - it.span.start }.thenByDescending { it.chain().count() }) ?: return emptyList()
		return innermost.chain().flatMap { scope -> scope.names.asReversed().filter { it.from <= offset } }.distinctBy { it.text }.toList()
	}
}
