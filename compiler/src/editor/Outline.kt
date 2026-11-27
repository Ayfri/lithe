package io.github.ayfri.lithe.compiler.editor

import io.github.ayfri.lithe.compiler.Diagnostics
import io.github.ayfri.lithe.compiler.LitheFile
import io.github.ayfri.lithe.compiler.LitheSource
import io.github.ayfri.lithe.compiler.MarkupParser
import io.github.ayfri.lithe.compiler.Prop
import io.github.ayfri.lithe.compiler.qualified

/** A component of the workspace, as the files that use it see it. [file] is what the parser reads of it, which may be partial while it is written. */
class Component(val source: LitheSource) {
	val name = source.componentName
	val qualifiedName = qualified(source.packageName, name)
	internal val file: LitheFile = parsed(source)
	internal val props: List<Prop> get() = file.props

	/** `Button(label: String, *attributes: Attributes<HTMLButtonElement>)`. */
	val signature: String
		get() = props.joinToString(prefix = "$name(", postfix = ")") { prop ->
			val star = if (prop.rest) "*" else ""
			val mutable = if (prop.mutable) "var " else ""
			val default = prop.default?.let { " = ${it.code}" }.orEmpty()
			"$star$mutable${prop.name}: ${prop.type.code}$default"
		}
}

/** What the parser reads of [source], errors left to the compiler. */
internal fun parsed(source: LitheSource): LitheFile = MarkupParser(source, Diagnostics(source)).parse()
