package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.Diagnostics
import io.github.ayfri.lithe.compiler.LitheFile
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.MarkupParser
import io.github.ayfri.lithe.compiler.Prop
import io.github.ayfri.lithe.compiler.Span
import io.github.ayfri.lithe.compiler.qualified

/** What the parser reads of [source], errors left to the compiler. */
internal fun parsed(source: LitheSource): LitheFile = MarkupParser(source, Diagnostics(source)).parse()

/** A component, as the files that use it see it. The parser may only read a part of it while it is written. */
class Component(val file: EditorFile) {
	constructor(source: LitheSource) : this(EditorFile(source.id, source))

	val source get() = file.source
	val name = source.componentName
	val qualifiedName = qualified(source.packageName, name)
	val id = SymbolId.OfComponent(file.key)
	internal val tree: LitheFile by lazy { parsed(source) }
	internal val props: List<Prop> get() = tree.props

	val declaration by lazy {
		Declaration(id, name, SymbolKind.Component, file, Span(0, 0), Span(0, file.content.length))
	}

	/** Where each prop is declared. */
	val propDeclarations: List<Declaration> by lazy {
		props.mapNotNull { prop ->
			val words = lex(file.content, prop.span).filter { it.kind == LexKind.Identifier || it.kind == LexKind.Keyword }
			val keyword = words.indexOfFirst { it.text == "val" || it.text == "var" }
			val written = words.getOrNull(keyword + 1) ?: return@mapNotNull null
			Declaration(SymbolId.OfProp(file.key, prop.name), prop.name, SymbolKind.Prop, file, written.span, prop.span, mutable = prop.mutable, reactive = true)
		}
	}

	fun prop(name: String) = props.firstOrNull { it.name == name }

	/** `Button(label: String, *attributes: Attributes<HTMLButtonElement>)`. */
	val signature: String
		get() = props.joinToString(prefix = "$name(", postfix = ")") { prop ->
			val star = if (prop.rest) "*" else ""
			val mutable = if (prop.mutable) "var " else ""
			val default = prop.default?.let { " = ${it.code}" }.orEmpty()
			"$star$mutable${prop.name}: ${prop.type.code}$default"
		}
}

private val PACKAGE = Regex("(?m)^package[ \\t]+([\\w.`]+)")

/** The top-level declarations of a `.kt` file, which its text alone tells: they stay good until it changes. */
class KotlinFile(val file: EditorFile) {
	val packageName = PACKAGE.find(file.content)?.groupValues?.get(1)?.replace("`", "").orEmpty()

	val declarations: List<Declaration> by lazy {
		val builder = IndexBuilder(file, Project(emptyList()))
		val top = builder.scope(Span(0, file.content.length), null)
		KotlinResolver(builder, top.span).run {
			hoist(top)
			run(top)
		}
		val hoisted = top.names.mapTo(LinkedHashSet()) { it.symbol }
		hoisted.mapNotNull(builder.declarations::get)
	}
}

/**
 * What the files of a build can name: its [components] and the declarations of its `.kt` [files], which [read] parses. A server gives back the ones it
 * already parsed, since the sources of the runtime alone take most of the time of a project.
 */
class Project(val components: List<Component>, files: List<EditorFile> = emptyList(), read: (EditorFile) -> KotlinFile = ::KotlinFile) {
	val kotlin: List<KotlinFile> = files.map(read)
	private val componentsByFile = components.associateBy { it.file.key }
	val componentsByName = components.associateBy { it.qualifiedName }
	val kotlinByName: Map<String, Declaration> by lazy {
		buildMap {
			/** The common declaration, which has the documentation, comes before the ones of the platforms. */
			for (file in kotlin) for (declaration in file.declarations) {
				putIfAbsent(qualified(file.packageName, declaration.text), declaration)
			}
		}
	}
	private val kotlinById by lazy { kotlinByName.values.associateBy { it.id } }

	fun component(symbol: SymbolId?) = (symbol as? SymbolId.OfComponent)?.let { componentsByFile[it.file] }

	fun componentOf(file: String) = componentsByFile[file]

	/** What a file declares for the others: a component, a prop or a `.kt` declaration. */
	fun declaration(symbol: SymbolId): Declaration? = when (symbol) {
		is SymbolId.OfComponent -> componentsByFile[symbol.file]?.declaration
		is SymbolId.OfProp -> componentsByFile[symbol.file]?.propDeclarations?.firstOrNull { it.id == symbol }
		is SymbolId.Declared -> if (symbol.file in componentsByFile) null else kotlinById[symbol]
		is SymbolId.OfStyleClass -> null
	}
}
