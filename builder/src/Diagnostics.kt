package io.github.ayfri.lithe.builder

import io.github.ayfri.lithe.compiler.SourceMap

/** A generated file of a component: [source] names its `.lithe` file in the build log, [map] tells where its lines come from. */
internal class Generated(val source: String, val map: SourceMap)

/** A place in a generated file, as the Kotlin compiler writes it. The prefix is greedy, so a project in a folder called `generated` still matches. */
private val PLACE = Regex("file:[^\\n]*/(generated/(?:jvm|js)/[^\\n:]*\\.lithe\\.kt):(\\d+):(\\d+)")

/**
 * [log] where each place the Kotlin compiler reports in the generated file of a component is the one of the `.lithe` file it comes from, printed like
 * the errors of the Lithe compiler. [components] are keyed by their path under the build folder.
 */
internal fun mapToSources(log: String, components: Map<String, Generated>): String = PLACE.replace(log) { match ->
	val (path, line, column) = match.destructured
	val component = components[path] ?: return@replace match.value
	val position = component.map.position(line.toInt(), column.toInt())
	"${component.source}:${position.line}:${position.column}:"
}
